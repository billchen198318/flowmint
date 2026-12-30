package org.qifu.fm.domain.externalapi;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Date;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.qifu.base.exception.ServiceException;
import org.qifu.fm.filter.FmExternalApiAuthenticationFilter;
import org.qifu.fm.mapper.FmApiAccessLogMapper;
import org.qifu.fm.service.IFmApiClientKeyService;
import org.qifu.fm.service.impl.FmApiAccessLogServiceImpl;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import tools.jackson.databind.ObjectMapper;

class FmExternalApiQuotaTest {
    private final SingleConnectionDataSource source =
            new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MariaDB", true);
    private final JdbcTemplate db = new JdbcTemplate(source);
    private FmExternalApiAccessLedger ledger;
    private FmExternalApiQuotaGuard guard;

    @BeforeEach
    void setup() throws Exception {
        db.execute("""
                CREATE TABLE fm_api_access_log (
                    OID VARCHAR PRIMARY KEY, TENANT_ID VARCHAR, ACCESS_ID VARCHAR, CLIENT_ID VARCHAR,
                    KEY_ID VARCHAR, REQUEST_ID VARCHAR, TRACE_ID VARCHAR, ENDPOINT_CODE VARCHAR,
                    REQUIRED_SCOPE VARCHAR, SOURCE_IP VARCHAR, USER_AGENT_SUMMARY VARCHAR, HTTP_STATUS INT,
                    RESULT_CODE VARCHAR, ELAPSED_MILLIS BIGINT, REQUEST_BYTES BIGINT, RESPONSE_BYTES BIGINT,
                    IDEMPOTENCY_KEY_HASH VARCHAR, PROCESS_INSTANCE_ID VARCHAR, BUSINESS_KEY VARCHAR,
                    REQUEST_DATE TIMESTAMP(3), CUSERID VARCHAR, CDATE TIMESTAMP(3))
                """);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setMapperLocations(new ClassPathResource("org/qifu/core/mapper/DB1Config.xml"),
                new ClassPathResource("org/qifu/fm/mapper/FmApiAccessLogMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        var logs = new FmApiAccessLogServiceImpl(session.getMapper(FmApiAccessLogMapper.class));
        ledger = new FmExternalApiAccessLedger(logs);
        guard = new FmExternalApiQuotaGuard(logs, new MockEnvironment());
    }

    @AfterEach
    void close() {
        source.destroy();
    }

    private FmExternalApiPrincipal principal(String tenant, String client, String key, int minute, int day) {
        return new FmExternalApiPrincipal(tenant, client, client, key,
                Set.of("runtime.request.submit", "runtime.request.read"), Set.of(), Set.of(),
                minute, day, "192.0.2.1");
    }

    private void record(FmExternalApiPrincipal user, Instant time) {
        ledger.record(user, "first", null, "runtime/requests/submit", "runtime.request.submit",
                null, 200, "SUCCESS", 1, 0, 0, null, Date.from(time));
    }

    @Test
    void minuteResetsAtWholeMinuteAndDayAtTaipeiMidnight() throws Exception {
        var first = principal("tenant", "client", "A", 1, 2);
        var otherKey = principal("tenant", "client", "B", 1, 2);
        var start = Instant.parse("2026-12-30T15:58:00Z");
        var beforeMinute = start.plusMillis(59999);
        var nextMinute = start.plusSeconds(60);
        var beforeMidnight = start.plusMillis(119999);
        var midnight = start.plusSeconds(120);
        record(first, start);
        try (var clock = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
            clock.when(Instant::now).thenReturn(beforeMinute);
            assertThrows(ServiceException.class, () -> guard.requireAvailable(otherKey));
            assertDoesNotThrow(() -> guard.requireAvailable(principal("other", "client", "B", 1, 2)));
            assertDoesNotThrow(() -> guard.requireAvailable(principal("tenant", "other", "B", 1, 2)));
            clock.when(Instant::now).thenReturn(nextMinute);
            guard.requireAvailable(otherKey);
            record(otherKey, nextMinute);
            var daily = principal("tenant", "client", "A", 3, 2);
            clock.when(Instant::now).thenReturn(beforeMidnight);
            assertThrows(ServiceException.class, () -> guard.requireAvailable(daily));
            clock.when(Instant::now).thenReturn(midnight);
            guard.requireAvailable(daily);
            guard.requireAvailable(first);
        }
    }

    @Test
    void statusEndpointSharesSubmitQuotaAcrossKeysAndAuditsMinuteAndDayRejections() throws Exception {
        var auth = mock(FmExternalApiAuthenticator.class);
        var mapper = new ObjectMapper();
        var filter = new FmExternalApiAuthenticationFilter(auth, mock(IFmApiClientKeyService.class),
                guard, ledger, mapper);
        var now = Instant.parse("2026-12-30T04:30:15Z");
        for (boolean minute : new boolean[] {true, false}) {
            String client = minute ? "minute" : "daily";
            int limit = minute ? 1 : 10;
            int day = minute ? 10 : 1;
            record(principal("tenant", client, "A", limit, day), minute ? now : now.minusSeconds(60));
            when(auth.authenticate("test-B", "192.0.2.1"))
                    .thenReturn(principal("tenant", client, "B", limit, day));
            String path = "/api/fm/external/v1/runtime/requests/status";
            var request = new MockHttpServletRequest("POST", path);
            request.setServletPath(path);
            request.setRemoteAddr("192.0.2.1");
            request.addHeader("Authorization", "Bearer test-B");
            request.addHeader("X-Request-Id", client);
            var response = new MockHttpServletResponse();
            var chain = new MockFilterChain();
            try (var clock = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
                clock.when(Instant::now).thenReturn(now);
                filter.doFilter(request, response, chain);
            }
            assertEquals(429, response.getStatus());
            assertNull(chain.getRequest());
            var body = mapper.readTree(response.getContentAsString());
            assertEquals("QUOTA_EXCEEDED", body.path("code").asString());
            assertEquals(client, body.path("requestId").asString());
            assertEquals(1, db.queryForObject("""
                    SELECT COUNT(*) FROM fm_api_access_log WHERE CLIENT_ID=? AND KEY_ID='B'
                    AND ENDPOINT_CODE='runtime/requests/status' AND HTTP_STATUS=429
                    AND RESULT_CODE='QUOTA_EXCEEDED' AND REQUEST_ID=?
                    """, Integer.class, client, client));
        }
    }
}

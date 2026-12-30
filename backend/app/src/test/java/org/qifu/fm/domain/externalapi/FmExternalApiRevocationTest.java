package org.qifu.fm.domain.externalapi;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.message.BaseSystemMessage;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.model.User;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.domain.tenant.FmTenantAccessGuard;
import org.qifu.fm.domain.tenant.FmTenantStatusGuard;
import org.qifu.fm.dto.command.FmApiKeyRevokeCommand;
import org.qifu.fm.entity.FmApiClient;
import org.qifu.fm.filter.FmExternalApiAuthenticationFilter;
import org.qifu.fm.logic.impl.FmExternalApiManagementLogicServiceImpl;
import org.qifu.fm.mapper.FmApiClientKeyMapper;
import org.qifu.fm.service.IFmApiClientService;
import org.qifu.fm.service.IFmTenantService;
import org.qifu.fm.service.impl.FmApiClientKeyServiceImpl;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import tools.jackson.databind.ObjectMapper;

class FmExternalApiRevocationTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final FmExternalApiAccessLedger audit = mock(FmExternalApiAccessLedger.class);
    private final FmExternalApiKeyService generator = new FmExternalApiKeyService(new MockEnvironment()
            .withProperty("fm.external-api.key-pepper", Base64.getEncoder().encodeToString(new byte[32])));

    @Test
    void submitAndStatusRefreshBothKeyAndClientState() throws Exception {
        try (var source = new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MariaDB", true);
                var users = mockStatic(UserUtils.class);
                var messages = mockStatic(BaseSystemMessage.class)) {
            var admin = mock(User.class);
            when(admin.getUsername()).thenReturn("admin");
            users.when(UserUtils::getCurrentUser).thenReturn(admin);
            messages.when(BaseSystemMessage::updateSuccess).thenReturn("updated");
            var db = new JdbcTemplate(source);
            db.execute("""
                    CREATE TABLE fm_api_client_key (
                        OID VARCHAR PRIMARY KEY, TENANT_ID VARCHAR, CLIENT_ID VARCHAR, KEY_ID VARCHAR UNIQUE,
                        KEY_PREFIX VARCHAR, KEY_LAST_FOUR VARCHAR, SECRET_HASH VARCHAR, EFFECTIVE_FROM TIMESTAMP,
                        EXPIRES_AT TIMESTAMP, REVOKED_AT TIMESTAMP, REVOKED_BY VARCHAR, REVOKE_REASON VARCHAR,
                        LAST_USED_AT TIMESTAMP, LAST_SOURCE_IP VARCHAR, FAILED_COUNT INT, STATUS VARCHAR,
                        LOCK_VERSION INT, CUSERID VARCHAR, CDATE TIMESTAMP, UUSERID VARCHAR, UDATE TIMESTAMP)
                    """);
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setMapperLocations(new ClassPathResource("org/qifu/core/mapper/DB1Config.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmApiClientKeyMapper.xml"));
            var session = new SqlSessionTemplate(factory.getObject());
            var keys = new FmApiClientKeyServiceImpl(session.getMapper(FmApiClientKeyMapper.class));
            var clients = mock(IFmApiClientService.class);
            var client = new FmApiClient();
            client.setOid("oid");
            client.setTenantId("tenant");
            client.setClientId("client");
            client.setClientCode("CLIENT");
            client.setAllowedScopes("[\"runtime.request.submit\",\"runtime.request.read\"]");
            client.setRateLimitPerMinute(60);
            client.setDailyQuota(100);
            client.setStatus("ACTIVE");
            when(clients.selectByPrimaryKey("oid")).thenReturn(result(client));
            when(clients.selectListByParams(anyMap())).thenReturn(result(List.of(client)));
            var management = new FmExternalApiManagementLogicServiceImpl(clients, keys, generator,
                    mock(FmTenantAccessGuard.class), mock(IFmTenantService.class), mapper);
            var auth = new FmExternalApiAuthenticator(keys, clients, generator,
                    mock(FmTenantStatusGuard.class), mapper);
            var filter = new FmExternalApiAuthenticationFilter(auth, keys,
                    mock(FmExternalApiQuotaGuard.class), audit, mapper);
            String a = issue(db, "A");
            String b = issue(db, "B");
            checkEndpoints(filter, a, 200);
            checkEndpoints(filter, b, 200);
            management.revokeKey(new FmApiKeyRevokeCommand("A", "test"));
            checkEndpoints(filter, a, 401);
            checkEndpoints(filter, b, 200);

            // Isolate the client check while B is still active.
            client.setStatus("INACTIVE");
            checkEndpoints(filter, b, 401);
            client.setStatus("ACTIVE");
            checkEndpoints(filter, b, 200);
            management.deactivate("oid");
            verify(clients).update(client);
            assertEquals("INACTIVE", client.getStatus());
            assertEquals(2, db.queryForObject(
                    "SELECT COUNT(*) FROM fm_api_client_key WHERE STATUS='REVOKED' AND REVOKED_BY='admin'",
                    Integer.class));
            checkEndpoints(filter, b, 401);
            for (String action : List.of("submit", "status")) {
                verify(audit, times(3)).recordAuthenticationFailure(eq("192.0.2.1"), any(), any(),
                        eq("runtime/requests/" + action), any(), any(), anyLong(), anyLong(), anyLong(),
                        any(), any());
            }
        }
    }

    private String issue(JdbcTemplate db, String oid) throws Exception {
        var key = generator.generate();
        db.update("""
                INSERT INTO fm_api_client_key
                    (OID,TENANT_ID,CLIENT_ID,KEY_ID,SECRET_HASH,EFFECTIVE_FROM,STATUS,LOCK_VERSION)
                VALUES (?,'tenant','client',?,?,TIMESTAMP '2000-01-01 00:00:00','ACTIVE',0)
                """, oid, key.keyId(), key.secretHash());
        return key.plainText();
    }

    private void checkEndpoints(FmExternalApiAuthenticationFilter filter, String token, int expected)
            throws Exception {
        for (String action : List.of("submit", "status")) {
            String path = "/api/fm/external/v1/runtime/requests/" + action;
            var request = new MockHttpServletRequest("POST", path);
            request.setServletPath(path);
            request.setRemoteAddr("192.0.2.1");
            request.addHeader("Authorization", "Bearer " + token);
            var response = new MockHttpServletResponse();
            var chain = new MockFilterChain();
            filter.doFilter(request, response, chain);
            assertEquals(expected, response.getStatus(), action);
            assertThrows(ServiceException.class, FmExternalApiContext::getRequired);
            if (expected == 401) {
                assertNull(chain.getRequest());
                String body = response.getContentAsString();
                assertFalse(body.contains(token));
                assertEquals("AUTHENTICATION_FAILED", mapper.readTree(body).path("code").asString());
            } else {
                assertNotNull(chain.getRequest());
            }
        }
    }

    private <T> DefaultResult<T> result(T value) {
        var result = new DefaultResult<T>();
        result.setValue(value);
        return result;
    }
}

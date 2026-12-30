package org.qifu.fm.domain.dataaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.PageOf;
import org.qifu.fm.domain.datasource.FmDataSourcePasswordCipher;
import org.qifu.fm.domain.datasource.FmDataSourcePoolRegistry;
import org.qifu.fm.domain.tenant.FmTenantAccessGuard;
import org.qifu.fm.dto.view.FmOptionView;
import org.qifu.fm.logic.impl.FmDataActionLogicServiceImpl;
import org.qifu.fm.mapper.FmDataActionMapper;
import org.qifu.fm.mapper.FmDataActionStepMapper;
import org.qifu.fm.mapper.FmDataActionVersionMapper;
import org.qifu.fm.mapper.FmDataSourcePoolMapper;
import org.qifu.fm.service.impl.FmDataActionServiceImpl;
import org.qifu.fm.service.impl.FmDataActionStepServiceImpl;
import org.qifu.fm.service.impl.FmDataActionVersionServiceImpl;
import org.qifu.fm.service.impl.FmDataSourcePoolServiceImpl;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.ObjectMapper;

class FmDataActionTenantRoutingTest {
    @Test
    void sharedCodesRouteOptionsDraftPublishedWritesAndAuditsToMatchingTenant() throws Exception {
        try (var source = new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MariaDB", true)) {
            var db = new JdbcTemplate(source);
            seed(db);
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setMapperLocations(new ClassPathResource("org/qifu/core/mapper/DB1Config.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmDataActionMapper.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmDataActionStepMapper.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmDataActionVersionMapper.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmDataSourcePoolMapper.xml"));
            var session = new SqlSessionTemplate(factory.getObject());
            var pools = new FmDataSourcePoolServiceImpl(session.getMapper(FmDataSourcePoolMapper.class));
            var registry = new FmDataSourcePoolRegistry(pools, mock(FmDataSourcePasswordCipher.class));
            var mapper = new ObjectMapper();
            var resolver = new FmDataActionParameterResolver(mapper);
            var conditions = new FmDataActionContinueConditionEvaluator(resolver);
            var validator = new FmDataActionSqlValidator(conditions);
            var named = new NamedParameterJdbcTemplate(db);
            var audits = new FmDataActionExecutionAuditQueryService(named, mock(FmTenantAccessGuard.class));
            var executor = new FmDataActionExecutor(registry, resolver, validator,
                    new FmDataActionExecutionAuditRecorder(named), mock(FmDataActionRateLimiter.class), conditions, mapper);
            var logic = new FmDataActionLogicServiceImpl(
                    new FmDataActionServiceImpl(session.getMapper(FmDataActionMapper.class)),
                    new FmDataActionVersionServiceImpl(session.getMapper(FmDataActionVersionMapper.class)),
                    new FmDataActionStepServiceImpl(session.getMapper(FmDataActionStepMapper.class)),
                    pools, validator, executor, mapper);
            try {
                var page = new PageOf();
                page.setShowRow("10");
                page.setSelect("1");
                for (String tenant : List.of("A", "B")) {
                    var external = new JdbcTemplate(registry.get(tenant, "pool-" + tenant));
                    external.execute("CREATE TABLE ledger (marker VARCHAR, units INT)");
                    external.update("INSERT INTO ledger VALUES (?,0)", tenant);
                }
                for (String tenant : List.of("B", "A")) {
                    String other = tenant.equals("A") ? "B" : "A";
                    assertEquals(List.of(new FmOptionView("POST", "POST / Action " + tenant)),
                            logic.publishedOptions(tenant).getValue());
                    assertEquals(List.of(new FmOptionView("pool-" + tenant, "SHARED / Pool " + tenant)),
                            logic.poolOptions(tenant).getValue());
                    assertEquals("Action " + tenant, logic.metadata(tenant, "POST").getValue().get("actionName"));
                    assertThrows(ServiceException.class, () -> logic.preview(
                            tenant, "action-" + other, 2, 1, Map.of(), "user"));
                    assertThrows(ServiceException.class, () -> registry.get(tenant, "pool-" + other));
                    var external = new JdbcTemplate(registry.get(tenant, "pool-" + tenant));
                    var draft = logic.preview(tenant, "action-" + tenant, 2, 1, Map.of(), "user").getValue();
                    assertEquals(Map.of("marker", tenant, "units", 2), draft.data().get("state"));
                    assertEquals(0, external.queryForObject("SELECT units FROM ledger", Integer.class));
                    var live = logic.execute(tenant, "POST", 1, Map.of(), "user").getValue();
                    assertEquals(Map.of("marker", tenant, "units", 1), live.data().get("state"));
                    assertEquals(1, external.queryForObject("SELECT units FROM ledger", Integer.class));
                    assertEquals(2, audits.find(Map.of("tenantId", tenant, "actionCode", "POST"), page).total());
                    for (var run : List.of(draft, live)) {
                        assertEquals(0, audits.find(Map.of("tenantId", other, "executionId", run.executionId()), page).total());
                        assertEquals(1, db.queryForObject("""
                                SELECT COUNT(*) FROM fm_data_action_execution_audit
                                WHERE EXECUTION_ID=? AND TENANT_ID=? AND ACTION_ID=? AND ACTION_CODE='POST'
                                  AND VERSION_NO=? AND ROLLBACK_ONLY=? AND EXECUTION_STATUS='SUCCESS'
                                """, Integer.class, run.executionId(), tenant, "action-" + tenant,
                                run == draft ? 2 : 1, run == draft ? "Y" : "N"));
                    }
                }
            } finally {
                registry.close();
            }
        }
    }

    private void seed(JdbcTemplate db) {
        db.execute("""
                CREATE TABLE fm_data_action (OID VARCHAR,TENANT_ID VARCHAR,ACTION_ID VARCHAR,ACTION_CODE VARCHAR,
                    ACTION_NAME VARCHAR,POOL_ID VARCHAR,ACTION_TYPE VARCHAR,REQUEST_SCHEMA VARCHAR,RESPONSE_MODE VARCHAR,
                    STATUS VARCHAR,CURRENT_VERSION_NO INT,RATE_LIMIT_PER_MINUTE INT,DESCRIPTION VARCHAR,
                    LOCK_VERSION INT,CUSERID VARCHAR,CDATE TIMESTAMP,UUSERID VARCHAR,UDATE TIMESTAMP)
                """);
        db.execute("""
                CREATE TABLE fm_data_action_version (OID VARCHAR,TENANT_ID VARCHAR,ACTION_ID VARCHAR,VERSION_NO INT,
                    VERSION_STATUS VARCHAR,CONTENT_SHA256 VARCHAR,ACTION_CONFIG VARCHAR,PUBLISHED_BY VARCHAR,
                    PUBLISHED_DATE TIMESTAMP,CUSERID VARCHAR,CDATE TIMESTAMP,UUSERID VARCHAR,UDATE TIMESTAMP)
                """);
        db.execute("""
                CREATE TABLE fm_data_action_step (OID VARCHAR,TENANT_ID VARCHAR,ACTION_ID VARCHAR,VERSION_NO INT,
                    STEP_ID VARCHAR,STEP_CODE VARCHAR,STEP_NAME VARCHAR,EXECUTION_ORDER INT,STATEMENT_TYPE VARCHAR,
                    EXECUTION_MODE VARCHAR,SQL_CONTENT VARCHAR,ARRAY_PATH VARCHAR,RESULT_KEY VARCHAR,RESULT_MODE VARCHAR,
                    EXPECT_AFFECTED_ROWS INT,CONTINUE_CONDITION VARCHAR,QUERY_TIMEOUT_SECONDS INT,MAX_ROWS INT,
                    RETRY_COUNT INT,RETRY_DELAY_MILLIS INT,STATUS VARCHAR,CUSERID VARCHAR,CDATE TIMESTAMP,
                    UUSERID VARCHAR,UDATE TIMESTAMP)
                """);
        db.execute("""
                CREATE TABLE fm_data_source_pool (OID VARCHAR,TENANT_ID VARCHAR,POOL_ID VARCHAR,POOL_CODE VARCHAR,
                    POOL_NAME VARCHAR,DB_TYPE VARCHAR,DRIVER_CLASS VARCHAR,JDBC_URL VARCHAR,USERNAME VARCHAR,
                    PASSWORD_CONTENT VARCHAR,MAXIMUM_POOL_SIZE INT,MINIMUM_IDLE INT,CONNECTION_TIMEOUT_MS BIGINT,
                    IDLE_TIMEOUT_MS BIGINT,MAX_LIFETIME_MS BIGINT,VALIDATION_QUERY VARCHAR,STATUS VARCHAR,
                    LOCK_VERSION INT,DESCRIPTION VARCHAR,CUSERID VARCHAR,CDATE TIMESTAMP,UUSERID VARCHAR,UDATE TIMESTAMP)
                """);
        db.execute("""
                CREATE TABLE fm_data_action_execution_audit (OID VARCHAR,EXECUTION_ID VARCHAR,TENANT_ID VARCHAR,
                    ACTION_ID VARCHAR,ACTION_CODE VARCHAR,VERSION_NO INT,LOGIN_ACCOUNT VARCHAR,EXECUTION_STATUS VARCHAR,
                    ROLLBACK_ONLY VARCHAR,STEP_COUNT INT,REQUEST_PARAMETER_COUNT INT,START_TIME TIMESTAMP,
                    END_TIME TIMESTAMP,DURATION_MS BIGINT,ERROR_MESSAGE VARCHAR,CDATE TIMESTAMP)
                """);
        for (String tenant : List.of("A", "B")) {
            String id = "action-" + tenant;
            db.update("""
                    INSERT INTO fm_data_source_pool (TENANT_ID,POOL_ID,POOL_CODE,POOL_NAME,DRIVER_CLASS,JDBC_URL,
                        MAXIMUM_POOL_SIZE,MINIMUM_IDLE,CONNECTION_TIMEOUT_MS,IDLE_TIMEOUT_MS,MAX_LIFETIME_MS,STATUS,LOCK_VERSION)
                    VALUES (?,?,'SHARED',?,'org.h2.Driver',?,1,1,5000,60000,1800000,'ACTIVE',1)
                    """, tenant, "pool-" + tenant, "Pool " + tenant, "jdbc:h2:mem:" + UUID.randomUUID());
            db.update("""
                    INSERT INTO fm_data_action (TENANT_ID,ACTION_ID,ACTION_CODE,ACTION_NAME,POOL_ID,ACTION_TYPE,
                        REQUEST_SCHEMA,STATUS,CURRENT_VERSION_NO,LOCK_VERSION)
                    VALUES (?,?,'POST',?,?,'TRANSACTION','{}','ACTIVE',1,1)
                    """, tenant, id, "Action " + tenant, "pool-" + tenant);
            for (int version : List.of(1, 2)) {
                db.update("""
                        INSERT INTO fm_data_action_version (TENANT_ID,ACTION_ID,VERSION_NO,VERSION_STATUS,ACTION_CONFIG)
                        VALUES (?,?,?,?,?)
                        """, tenant, id, version, version == 1 ? "PUBLISHED" : "DRAFT", """
                        {"actionName":"Action %s","poolId":"pool-%s","actionType":"TRANSACTION",
                         "requestSchema":"{}","responseMode":"JSON","status":"ACTIVE"}
                        """.formatted(tenant, tenant));
                db.update("""
                        INSERT INTO fm_data_action_step (TENANT_ID,ACTION_ID,VERSION_NO,EXECUTION_ORDER,
                            STATEMENT_TYPE,EXECUTION_MODE,SQL_CONTENT,RESULT_MODE,RESULT_KEY,STATUS)
                        VALUES (?,?,?,1,'UPDATE','ONCE',?,'NONE','write','ACTIVE'),
                               (?,?,?,2,'SELECT_ONE','ONCE','SELECT marker,units FROM ledger','OBJECT','state','ACTIVE')
                        """, tenant, id, version, "UPDATE ledger SET units=units+" + version, tenant, id, version);
            }
        }
    }
}

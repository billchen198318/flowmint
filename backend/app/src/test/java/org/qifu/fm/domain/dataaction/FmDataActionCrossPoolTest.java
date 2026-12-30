package org.qifu.fm.domain.dataaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import com.zaxxer.hikari.HikariDataSource;
import org.flowable.engine.ProcessEngineConfiguration;
import org.flowable.engine.delegate.JavaDelegate;
import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;
import org.qifu.fm.domain.datasource.FmDataSourcePoolRegistry;
import org.qifu.fm.entity.FmDataAction;
import org.qifu.fm.entity.FmDataActionStep;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.ObjectMapper;

class FmDataActionCrossPoolTest {
    private static final String BPMN = """
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
              xmlns:flowable="http://flowable.org/bpmn" targetNamespace="T30">
              <process id="externalWrite" isExecutable="true">
                <startEvent id="start"/>
                <sequenceFlow id="a" sourceRef="start" targetRef="write"/>
                <serviceTask id="write" flowable:async="true" flowable:delegateExpression="${writeExternal}">
                  <extensionElements>
                    <flowable:failedJobRetryTimeCycle>R0/PT1M</flowable:failedJobRetryTimeCycle>
                  </extensionElements>
                </serviceTask>
                <sequenceFlow id="b" sourceRef="write" targetRef="later"/>
                <serviceTask id="later" flowable:delegateExpression="${laterStep}"/>
                <sequenceFlow id="c" sourceRef="later" targetRef="end"/>
                <endEvent id="end"/>
              </process>
            </definitions>
            """;

    @Test
    void externalCommitSurvivesFailedJobAndReplayNeedsABusinessGuard() throws Exception {
        try (var pool = new HikariDataSource()) {
            pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MariaDB");
            var jdbc = new JdbcTemplate(pool);
            jdbc.execute("""
                    CREATE TABLE posting (tenant_id VARCHAR, doc VARCHAR, units INT,
                        PRIMARY KEY (tenant_id, doc))
                    """);
            jdbc.update("INSERT INTO posting VALUES ('T','plain',0),('T','guarded',0)");
            var registry = mock(FmDataSourcePoolRegistry.class);
            when(registry.get("T", "external")).thenReturn(pool);
            var mapper = new ObjectMapper();
            var resolver = new FmDataActionParameterResolver(mapper);
            var conditions = new FmDataActionContinueConditionEvaluator(resolver);
            var executor = new FmDataActionExecutor(registry, resolver, new FmDataActionSqlValidator(conditions),
                    mock(FmDataActionExecutionAuditRecorder.class), mock(FmDataActionRateLimiter.class),
                    conditions, mapper);
            var action = new FmDataAction();
            action.setTenantId("T");
            action.setPoolId("external");
            action.setActionCode("POST");
            action.setActionType("TRANSACTION");
            var plain = update("units=units+1", "");
            var guarded = update("units=1", " AND units=0");
            var missing = update("units=1", " AND units=-1");
            missing.setExpectAffectedRows(1);
            assertThrows(ServiceException.class, () -> executor.execute(action, 1,
                    List.of(plain, missing), Map.of("doc", "plain"), "user", false));
            assertEquals(0, units(jdbc, "plain"));

            var fail = new AtomicBoolean();
            var counts = new ArrayList<Object>();
            JavaDelegate write = execution -> {
                String doc = execution.getProcessInstanceBusinessKey();
                var result = executor.execute(action, 1, List.of("plain".equals(doc) ? plain : guarded),
                        Map.of("doc", doc), "user", false);
                counts.add(((Map<?, ?>) result.data().get("posting")).get("affectedRows"));
                execution.setVariable("posted", true);
            };
            JavaDelegate later = execution -> {
                if (fail.get()) throw new IllegalStateException("T30 downstream failure");
            };
            var config = ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                    .setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1")
                    .setDatabaseSchemaUpdate("true").setAsyncExecutorActivate(false);
            var beans = new HashMap<Object, Object>();
            beans.put("writeExternal", write);
            beans.put("laterStep", later);
            config.setBeans(beans);
            var engine = config.buildProcessEngine();
            try {
                engine.getRepositoryService().createDeployment().addString("t30.bpmn20.xml", BPMN).deploy();
                var runtime = engine.getRuntimeService();
                var jobs = engine.getManagementService();
                for (String doc : List.of("plain", "guarded")) {
                    counts.clear();
                    fail.set(true);
                    var process = runtime.startProcessInstanceByKey("externalWrite", doc);
                    var job = jobs.createJobQuery().processInstanceId(process.getId()).singleResult();
                    assertThrows(RuntimeException.class, () -> jobs.executeJob(job.getId()));
                    assertEquals(List.of(1), counts);
                    assertEquals(1, units(jdbc, doc));
                    assertEquals(false, runtime.hasVariable(process.getId(), "posted"));
                    assertEquals(0, jobs.createJobQuery().processInstanceId(process.getId()).count());
                    assertEquals(0, jobs.createTimerJobQuery().processInstanceId(process.getId()).count());
                    var failed = jobs.createDeadLetterJobQuery().processInstanceId(process.getId()).singleResult();
                    assertTrue(failed.getExceptionMessage().contains("T30 downstream failure"));
                    fail.set(false);
                    var retry = jobs.moveDeadLetterJobToExecutableJob(failed.getId(), 1);
                    jobs.executeJob(retry.getId());
                    assertEquals(0, runtime.createProcessInstanceQuery().processInstanceId(process.getId()).count());
                    boolean protectedWrite = "guarded".equals(doc);
                    assertEquals(List.of(1, protectedWrite ? 0 : 1), counts);
                    assertEquals(protectedWrite ? 1 : 2, units(jdbc, doc));
                }
                // Explicit correction of the known duplicate, conditional on the observed state.
                String correction = "UPDATE posting SET units=1 WHERE tenant_id='T' AND doc='plain' AND units=2";
                assertEquals(1, jdbc.update(correction));
                assertEquals(0, jdbc.update(correction));
                assertEquals(1, units(jdbc, "plain"));
            } finally {
                engine.close();
            }
        }
    }

    private int units(JdbcTemplate jdbc, String doc) {
        return jdbc.queryForObject("SELECT units FROM posting WHERE tenant_id='T' AND doc=?", Integer.class, doc);
    }

    private FmDataActionStep update(String assignment, String condition) {
        var step = new FmDataActionStep();
        step.setStatus("ACTIVE");
        step.setStepCode("post");
        step.setStatementType("UPDATE");
        step.setExecutionMode("ONCE");
        step.setResultKey("posting");
        step.setResultMode("AFFECTED_ROWS");
        step.setSqlContent("UPDATE posting SET " + assignment + " WHERE tenant_id=:tenantId AND doc=:doc" + condition);
        return step;
    }
}

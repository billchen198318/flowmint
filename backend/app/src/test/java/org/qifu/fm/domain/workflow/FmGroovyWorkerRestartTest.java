package org.qifu.fm.domain.workflow;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.qifu.fm.entity.FmSystemTaskAttempt;
import org.qifu.fm.logic.IFmGroovyRecoveryLogicService;
import org.qifu.fm.logic.impl.FmGroovyRecoveryLogicServiceImpl;
import org.qifu.fm.mapper.FmSystemTaskAttemptMapper;
import org.qifu.fm.mapper.FmSystemTaskExecutionMapper;
import org.qifu.fm.service.impl.FmSystemTaskAttemptServiceImpl;
import org.qifu.fm.service.impl.FmSystemTaskExecutionServiceImpl;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

class FmGroovyWorkerRestartTest {
    @Test
    void interruptedScriptBecomesOneIncidentWithoutReplay(@TempDir Path dir) throws Exception {
        Path marker = dir.resolve("effects.txt");
        Path log = dir.resolve("worker.log");
        var child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), Worker.class.getName(), dir.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            while (child.isAlive() && System.nanoTime() < deadline
                    && (!Files.exists(marker) || Files.size(marker) == 0)) {
                Thread.sleep(25);
            }
            if (!child.isAlive() || !Files.exists(marker)) fail(Files.readString(log));
            assertEquals(List.of("accepted"), Files.readAllLines(marker));
        } finally {
            if (child.isAlive()) child.destroyForcibly().waitFor();
        }

        try (var app = new Ledger(dir)) {
            var running = app.tx.execute(status -> app.executions.lockInvocation("T", "local-test"));
            assertEquals("RUNNING", running.getStatus());
            assertEquals(1, running.getGeneration());
            assertEquals(1, running.getAttemptNo());
            assertNull(running.getIncidentOid());
            var recovery = new FmGroovyRecoveryLogicServiceImpl(app.executions, app.attempts);
            IFmGroovyRecoveryLogicService transactional = (tenant, invocation, generation) ->
                    app.tx.execute(status -> recovery.expire(tenant, invocation, generation));
            var reaper = new FmGroovyLeaseReaper(app.executions, transactional, true, "T");
            reaper.reap();
            assertTrue(app.executions.findIncidents("T", "local-test", 0, 10).isEmpty());
            long remaining = running.getLeaseUntil().getTime() - System.currentTimeMillis();
            assertTrue(remaining > 0 && remaining <= 15000);
            Thread.sleep(remaining + 50);
            reaper.reap();
            var incidents = app.executions.findIncidents("T", "local-test", 0, 10);
            assertEquals(1, incidents.size());
            var incident = incidents.getFirst();
            assertEquals("E", incident.getIncidentOid());
            assertEquals("P", incident.getProcessInstanceId());
            assertEquals("calculate", incident.getNodeId());
            assertEquals("FAILED", incident.getStatus());
            assertEquals("GROOVY_LEASE_EXPIRED", incident.getErrorCode());
            assertFalse(incident.getCompletedAt().before(running.getLeaseUntil()));

            reaper.reap();
            assertFalse(transactional.expire("T", "local-test", 1));
            Date late = new Date(incident.getCompletedAt().getTime() + 60000);
            assertTrue(app.executions.findAutomaticRetries("T", late, null, 100).isEmpty());
            app.tx.executeWithoutResult(status -> {
                assertEquals(0, app.executions.claim("T", "E", 1, late, new Date(late.getTime() + 10000)));
                assertEquals(0, app.attempts.finish("T", "E", "local-attempt", 1, "SUCCEEDED", late, null));
                assertEquals(0, app.executions.complete("T", "E", 1, late, "a".repeat(64), "late"));
                var row = app.executions.lockInvocation("T", "local-test");
                assertEquals(incident.getCompletedAt(), row.getCompletedAt());
                assertEquals("FAILED", row.getStatus());
                assertNull(row.getFormSnapshotOid());
                assertNull(row.getResultSha256());
                assertNull(row.getLeaseUntil());
            });
            var attempts = app.attempts.selectListByParams(Map.of("tenantId", "T", "executionOid", "E")).getValue();
            assertEquals(1, attempts.size());
            var attempt = attempts.getFirst();
            assertEquals("local-attempt", attempt.getRequestId());
            assertEquals("ABANDONED", attempt.getStatus());
            assertEquals(incident.getErrorCode(), attempt.getErrorCode());
            assertEquals(incident.getCompletedAt(), attempt.getCompletedAt());
            assertEquals(List.of("accepted"), Files.readAllLines(marker));
        }
    }

    public static class Worker {
        public static void main(String[] args) throws Exception {
            var dir = Path.of(args[0]);
            try (var app = new Ledger(dir)) {
                var runner = new FmGroovyRuntimeRunner(true, false, "", "", "", "", "");
                var profile = runner.profile();
                System.setProperty("t52.marker", dir.resolve("effects.txt").toString());
                var request = FmGroovyInProcessTestRequest.bytes("RUN", """
                        new File(System.getProperty('t52.marker')).append('accepted\\n', 'UTF-8')
                        Thread.sleep(30000)
                        return [total: 25]
                        """);
                app.claim(profile.canonical());
                runner.execute("T", profile, request, 10000);
                fail("Worker unexpectedly completed");
            }
        }
    }

    static class Ledger implements AutoCloseable {
        final java.sql.Connection keepAlive;
        final JdbcTemplate jdbc;
        final TransactionTemplate tx;
        final FmSystemTaskExecutionServiceImpl executions;
        final FmSystemTaskAttemptServiceImpl attempts;

        Ledger(Path dir) throws Exception {
            var source = new DriverManagerDataSource("jdbc:h2:file:" + dir.resolve("ledger").toAbsolutePath()
                    + ";MODE=MariaDB;WRITE_DELAY=0", "sa", "");
            keepAlive = source.getConnection();
            jdbc = new JdbcTemplate(source);
            tx = new TransactionTemplate(new DataSourceTransactionManager(source));
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(source);
            // H2 MariaDB mode lacks DIV. Both timestamps have millisecond precision.
            var xml = new ClassPathResource("org/qifu/fm/mapper/FmSystemTaskAttemptMapper.xml")
                    .getContentAsString(StandardCharsets.UTF_8).replace(" DIV 1000", " / 1000");
            factory.setMapperLocations(new ClassPathResource("org/qifu/core/mapper/DB1Config.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmSystemTaskExecutionMapper.xml"),
                    new ByteArrayResource(xml.getBytes(StandardCharsets.UTF_8)));
            var session = new SqlSessionTemplate(factory.getObject());
            executions = new FmSystemTaskExecutionServiceImpl(session.getMapper(FmSystemTaskExecutionMapper.class));
            attempts = new FmSystemTaskAttemptServiceImpl(session.getMapper(FmSystemTaskAttemptMapper.class));
        }

        void claim(String profile) {
            jdbc.execute("""
                    CREATE TABLE fm_system_task_execution (
                      OID VARCHAR PRIMARY KEY, TENANT_ID VARCHAR, INVOCATION_ID VARCHAR, PARENT_INVOCATION_ID VARCHAR,
                      PROCESS_INSTANCE_ID VARCHAR, PROCESS_DEF_ID VARCHAR, VERSION_NO INT, NODE_ID VARCHAR,
                      FLOWABLE_EXECUTION_ID VARCHAR, FIRST_JOB_ID VARCHAR, TASK_TYPE VARCHAR, BINDING_SHA256 VARCHAR,
                      MANIFEST_SHA256 VARCHAR, INPUT_REVISION_NO INT, FORM_DATA_ID VARCHAR, EXPECTED_FORM_LOCK INT,
                      INPUT_CONTENT VARCHAR, CONTEXT_CONTENT VARCHAR, INPUT_SHA256 VARCHAR, STARTED_AT TIMESTAMP,
                      STATUS VARCHAR, GENERATION INT, ATTEMPT_NO INT, LEASE_UNTIL TIMESTAMP, NEXT_ATTEMPT_AT TIMESTAMP,
                      RESULT_SHA256 VARCHAR, FORM_SNAPSHOT_OID VARCHAR, INCIDENT_OID VARCHAR, ERROR_CODE VARCHAR,
                      COMPLETED_AT TIMESTAMP, CUSERID VARCHAR, CDATE TIMESTAMP, UNIQUE(TENANT_ID, INVOCATION_ID))
                    """);
            jdbc.execute("""
                    CREATE TABLE fm_system_task_attempt (
                      OID VARCHAR PRIMARY KEY, TENANT_ID VARCHAR, EXECUTION_OID VARCHAR, ATTEMPT_NO INT,
                      GENERATION INT, REQUEST_ID VARCHAR, ENGINE_PROFILE VARCHAR, STARTED_AT TIMESTAMP,
                      LEASE_UNTIL TIMESTAMP, STATUS VARCHAR, COMPLETED_AT TIMESTAMP, DURATION_MS BIGINT,
                      ERROR_CODE VARCHAR, CUSERID VARCHAR, CDATE TIMESTAMP, UNIQUE(TENANT_ID, EXECUTION_OID, GENERATION))
                    """);
            Date now = new Date();
            Date lease = new Date(now.getTime() + 15000);
            tx.executeWithoutResult(status -> {
                jdbc.update("""
                        INSERT INTO fm_system_task_execution
                        (OID,TENANT_ID,INVOCATION_ID,PROCESS_INSTANCE_ID,PROCESS_DEF_ID,VERSION_NO,NODE_ID,
                         TASK_TYPE,STARTED_AT,STATUS,GENERATION,ATTEMPT_NO)
                        VALUES ('E','T','local-test','P','T52',1,'calculate','GROOVY',?,'READY',0,0)
                        """, now);
                assertEquals(1, executions.claim("T", "E", 0, now, lease));
                var attempt = new FmSystemTaskAttempt();
                attempt.setTenantId("T");
                attempt.setExecutionOid("E");
                attempt.setRequestId("local-attempt");
                attempt.setEngineProfile(profile);
                attempt.setAttemptNo(1);
                attempt.setGeneration(1);
                attempt.setStartedAt(now);
                attempt.setLeaseUntil(lease);
                attempt.setStatus("RUNNING");
                attempts.insert(attempt);
            });
        }

        @Override public void close() throws Exception {
            keepAlive.close();
        }
    }
}

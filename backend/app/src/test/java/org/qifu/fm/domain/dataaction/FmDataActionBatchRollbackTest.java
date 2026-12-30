package org.qifu.fm.domain.dataaction;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;
import org.qifu.fm.domain.datasource.FmDataSourcePoolRegistry;
import org.qifu.fm.entity.FmDataAction;
import org.qifu.fm.entity.FmDataActionStep;
import org.springframework.jdbc.core.JdbcTemplate;

import com.zaxxer.hikari.HikariDataSource;
import tools.jackson.databind.ObjectMapper;

class FmDataActionBatchRollbackTest {
    @Test
    void handlesStoppedAndContinuingDriversWithoutGuessingMissingResults() {
        assertEquals(1, FmDataActionExecutor.failedIndex(new int[]{1}, 3));
        assertEquals(1, FmDataActionExecutor.failedIndex(new int[]{1, java.sql.Statement.EXECUTE_FAILED, 1}, 3));
        assertEquals(-1, FmDataActionExecutor.failedIndex(null, 3));
        assertEquals(-1, FmDataActionExecutor.failedIndex(new int[]{1, 1, 1}, 3));
    }

    @Test
    void middleFailureRollsBackHeaderAndLinesAndStopsBeforeFinish() throws Exception {
        try (var pool = new HikariDataSource()) {
            pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MariaDB");
            var jdbc = new JdbcTemplate(pool);
            jdbc.execute("CREATE TABLE docs (id INT PRIMARY KEY, done INT)");
            jdbc.execute("CREATE TABLE lines (id INT PRIMARY KEY, doc INT REFERENCES docs(id))");
            // Sequence increments survive rollback, so a rolled-back finish is still observable.
            jdbc.execute("CREATE SEQUENCE finish_seq START WITH 1");
            var registry = mock(FmDataSourcePoolRegistry.class);
            when(registry.get("T47", "local")).thenReturn(pool);
            var mapper = new ObjectMapper();
            var resolver = new FmDataActionParameterResolver(mapper);
            var conditions = new FmDataActionContinueConditionEvaluator(resolver);
            var audit = mock(FmDataActionExecutionAuditRecorder.class);
            var executor = new FmDataActionExecutor(registry, resolver, new FmDataActionSqlValidator(conditions),
                    audit, mock(FmDataActionRateLimiter.class), conditions, mapper);
            var action = new FmDataAction();
            action.setTenantId("T47");
            action.setPoolId("local");
            action.setActionCode("POST");
            action.setActionType("TRANSACTION");
            var header = step("header", "INSERT", "INSERT INTO docs VALUES (7,0)");
            var lines = step("lines", "INSERT", "INSERT INTO lines VALUES (:lineId,7)");
            lines.setExecutionMode("FOR_EACH");
            lines.setArrayPath("$.items");
            var finish = step("finish", "UPDATE", "UPDATE docs SET done=NEXT VALUE FOR finish_seq WHERE id=7");
            var steps = List.of(header, lines, finish);
            var failure = assertThrows(ServiceException.class,
                    () -> executor.execute(action, 1, steps, input(1), "tester", false));
            assertEmpty(jdbc);
            verify(audit).record(anyString(), eq(action), eq(1), eq("tester"), eq(false),
                    eq(3), anyInt(), any(), same(failure));
            assertEquals("Data Action Step 執行失敗：lines，索引 1", failure.getMessage());

            lines.setResultMode("GENERATED_KEY");
            var keyFailure = assertThrows(ServiceException.class,
                    () -> executor.execute(action, 1, steps, input(1), "tester", false));
            assertEquals(failure.getMessage(), keyFailure.getMessage());
            assertEmpty(jdbc);
            lines.setResultMode("AFFECTED_ROWS");

            lines.setStatementType("UPDATE");
            lines.setSqlContent("UPDATE docs SET done=:lineId WHERE id=7 AND :lineId<>2");
            var mismatch = assertThrows(ServiceException.class,
                    () -> executor.execute(action, 1, steps, input(2), "tester", false));
            assertTrue(mismatch.getMessage().contains("lines，索引 1"));
            assertEmpty(jdbc);

            lines.setStatementType("INSERT");
            lines.setSqlContent("INSERT INTO lines VALUES (:lineId,7)");
            var preview = executor.execute(action, 1, steps, input(2), "tester", true);
            assertTrue(preview.rolledBack());
            assertEmpty(jdbc);
            var committed = executor.execute(action, 1, steps, input(2), "tester", false);
            assertFalse(committed.rolledBack());
            assertEquals(Map.of("header", Map.of("affectedRows", 1),
                    "lines", Map.of("affectedRows", 3, "batchSize", 3),
                    "finish", Map.of("affectedRows", 1)), committed.data());
            assertEquals(committed.data(), preview.data());
            assertEquals(2, jdbc.queryForObject("SELECT done FROM docs", Integer.class));
            assertEquals(List.of(1, 2, 3), jdbc.queryForList("SELECT id FROM lines ORDER BY id", Integer.class));
        }
    }

    private static Map<String, Object> input(int middle) {
        return Map.of("lineId", 0, "items", List.of(Map.of("lineId", 1),
                Map.of("lineId", middle), Map.of("lineId", 3)));
    }

    private static void assertEmpty(JdbcTemplate jdbc) {
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM docs", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM lines", Integer.class));
    }

    private static FmDataActionStep step(String code, String type, String sql) {
        var step = new FmDataActionStep();
        step.setStatus("ACTIVE");
        step.setStepCode(code);
        step.setResultKey(code);
        step.setStatementType(type);
        step.setSqlContent(sql);
        step.setExecutionMode("ONCE");
        step.setResultMode("AFFECTED_ROWS");
        step.setExpectAffectedRows(1);
        return step;
    }
}

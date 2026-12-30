package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.qifu.base.exception.ServiceException;
import org.qifu.fm.flowable.FmTaskAssignmentListener;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionSystemException;

class FmTaskApprovalDisconnectTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void lostCommitResponseNeverSplitsApproval(boolean committed) throws Exception {
        var source = new DisconnectSource();
        try (var app = new FmTaskApprovalRestartTest.App(source)) {
            app.seed();
            app.jdbc.update("UPDATE fm_form_data SET data_content=? WHERE tenant_id='T' AND form_data_id='F'",
                    "{\"amount\":100}");
            app.engine.getRuntimeService().setVariable(app.pid, FmTaskAssignmentListener.VARIABLE_FORM_DATA,
                    Map.of("amount", 100));
            check(app, false);
            source.commitBeforeDisconnect = committed;
            var failure = assertThrows(TransactionSystemException.class, () ->
                    app.tx.executeWithoutResult(status -> {
                        app.approve(Map.of("amount", 200));
                        check(app, true);
                        // Arm only after all writes are visible inside this transaction.
                        source.armed = true;
                    }));
            var cause = assertInstanceOf(SQLTransientConnectionException.class, failure.getCause());
            assertEquals("08006", cause.getSQLState());
            assertFalse(source.armed);

            // DriverManagerDataSource opens new physical connections for these reads.
            check(app, committed);
            if (!committed) {
                app.tx.executeWithoutResult(status -> app.approve(Map.of("amount", 200)));
                check(app, true);
            }
            var duplicate = assertThrows(ServiceException.class, () ->
                    app.tx.executeWithoutResult(status -> app.approve(Map.of("amount", 200))));
            assertTrue(duplicate.getMessage().contains("已處理"));
            check(app, true);
        }
    }

    private static void check(FmTaskApprovalRestartTest.App app, boolean applied) {
        int revision = applied ? 2 : 1;
        int amount = applied ? 200 : 100;
        String content = "{\"amount\":" + amount + "}";
        app.check(applied, revision, content);
        assertEquals(1, app.jdbc.queryForObject("""
                SELECT COUNT(*) FROM fm_form_data WHERE tenant_id='T' AND form_data_id='F'
                    AND business_key='K' AND revision_no=? AND data_content=?
                """, Integer.class, revision, content));
        assertEquals(Map.of("amount", amount), app.engine.getRuntimeService().getVariable(
                app.pid, FmTaskAssignmentListener.VARIABLE_FORM_DATA));
    }

    private static final class DisconnectSource extends DriverManagerDataSource {
        boolean armed;
        boolean commitBeforeDisconnect;

        DisconnectSource() {
            // Flowable's H2 schema uses IDENTITY, unavailable in H2's MariaDB mode.
            super("jdbc:h2:mem:" + UUID.randomUUID(), "sa", "");
        }

        @Override
        public Connection getConnection() throws SQLException {
            Connection physical = super.getConnection();
            return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                        if (armed && method.getName().equals("commit")) {
                            armed = false;
                            if (commitBeforeDisconnect) physical.commit();
                            physical.close();
                            throw new SQLTransientConnectionException("T53 disconnected at commit", "08006");
                        }
                        try {
                            return method.invoke(physical, args);
                        } catch (InvocationTargetException error) {
                            throw error.getCause();
                        }
                    });
        }
    }
}

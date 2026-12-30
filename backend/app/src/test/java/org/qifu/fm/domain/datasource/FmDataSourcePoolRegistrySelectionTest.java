package org.qifu.fm.domain.datasource;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.fm.entity.FmDataSourcePool;
import org.qifu.fm.service.IFmDataSourcePoolService;
import org.springframework.jdbc.core.JdbcTemplate;

class FmDataSourcePoolRegistrySelectionTest {

    @Test
    void identicalPoolIdsAndVersionsRemainIsolatedWhenOneTenantReloads() {
        var pools = mock(IFmDataSourcePoolService.class);
        var cipher = mock(FmDataSourcePasswordCipher.class);
        var rows = new DefaultResult<List<FmDataSourcePool>>();
        rows.setValue(List.of(pool("A"), pool("B")));
        when(pools.selectListByParams(anyMap(), anyString(), anyString())).thenReturn(rows);
        var registry = new FmDataSourcePoolRegistry(pools, cipher);
        try {
            var a = registry.get("A", "shared");
            var b = registry.get("B", "shared");
            var first = new JdbcTemplate(a);
            var second = new JdbcTemplate(b);
            first.execute("CREATE TABLE options AS SELECT 'A' AS label");
            second.execute("CREATE TABLE options AS SELECT 'B' AS label");
            assertSame(a, registry.get("A", "shared"));
            assertEquals("A", first.queryForObject("SELECT label FROM options", String.class));
            rows.getValue().get(0).setLockVersion(2);
            registry.get("A", "shared");
            assertTrue(a.isClosed());
            assertSame(b, registry.get("B", "shared"));
            assertEquals("B", second.queryForObject("SELECT label FROM options", String.class));
        } finally {
            registry.close();
        }
    }

    private FmDataSourcePool pool(String tenant) {
        var pool = new FmDataSourcePool();
        pool.setTenantId(tenant);
        pool.setPoolId("shared");
        pool.setPoolCode(tenant);
        pool.setStatus("ACTIVE");
        pool.setLockVersion(1);
        pool.setDriverClass("org.h2.Driver");
        pool.setJdbcUrl("jdbc:h2:mem:" + java.util.UUID.randomUUID());
        pool.setMaximumPoolSize(1);
        pool.setMinimumIdle(1);
        pool.setConnectionTimeoutMs(5000L);
        pool.setIdleTimeoutMs(60000L);
        pool.setMaxLifetimeMs(1800000L);
        return pool;
    }

    @Test
    void refusesWrongOrInactivePoolReturnedByService() {
        IFmDataSourcePoolService pools = mock(IFmDataSourcePoolService.class);
        FmDataSourcePasswordCipher cipher = mock(FmDataSourcePasswordCipher.class);
        FmDataSourcePool wrong = new FmDataSourcePool();
        wrong.setTenantId("tenant");
        wrong.setPoolId("other-pool");
        wrong.setStatus("ACTIVE");
        FmDataSourcePool inactive = new FmDataSourcePool();
        inactive.setTenantId("tenant");
        inactive.setPoolId("requested-pool");
        inactive.setStatus("INACTIVE");
        DefaultResult<List<FmDataSourcePool>> result = new DefaultResult<>();
        result.setValue(List.of(wrong, inactive));
        when(pools.selectListByParams(anyMap(), anyString(), anyString()))
                .thenReturn(result);

        assertThrows(ServiceException.class,
                () -> new FmDataSourcePoolRegistry(pools, cipher)
                        .get("tenant", "requested-pool"));
        verify(cipher, never()).decrypt(anyString());
    }
}

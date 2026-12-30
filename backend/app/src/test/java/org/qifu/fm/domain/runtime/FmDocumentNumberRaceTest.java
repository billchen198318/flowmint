package org.qifu.fm.domain.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.RepeatedTest;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.qifu.base.exception.ServiceException;
import org.qifu.fm.entity.FmDocumentNumberRule;
import org.qifu.fm.mapper.FmDocumentSequenceMapper;
import org.qifu.fm.service.IFmDocumentNumberRuleService;
import org.qifu.fm.service.impl.FmDocumentSequenceServiceImpl;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

class FmDocumentNumberRaceTest {
    private static final String TYPE = "PURCHASE_REQUEST";
    private static final Date BOUNDARY = Date.from(Instant.parse("2026-12-31T16:00:00Z"));

    @RepeatedTest(3)
    void concurrentFirstUseAndRollbackRespectTenantAndLocalMonth() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MariaDB;LOCK_TIMEOUT=15000", "sa", "");
        try (var keepAlive = source.getConnection(); var pool = Executors.newFixedThreadPool(8)) {
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("""
                    CREATE TABLE fm_document_sequence (
                      OID CHAR(36) PRIMARY KEY, TENANT_ID VARCHAR(32) NOT NULL,
                      DOCUMENT_TYPE VARCHAR(64) NOT NULL, PERIOD_KEY VARCHAR(10) NOT NULL,
                      CURRENT_NO BIGINT NOT NULL, LOCK_VERSION BIGINT NOT NULL,
                      CUSERID VARCHAR(64), CDATE TIMESTAMP, UUSERID VARCHAR(64), UDATE TIMESTAMP,
                      UNIQUE (TENANT_ID, DOCUMENT_TYPE, PERIOD_KEY))
                    """);
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setMapperLocations(new ClassPathResource("org/qifu/core/mapper/DB1Config.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmDocumentSequenceMapper.xml"));
            var mapper = new SqlSessionTemplate(factory.getObject()).getMapper(FmDocumentSequenceMapper.class);
            var rules = mock(IFmDocumentNumberRuleService.class);
            var rule = new FmDocumentNumberRule();
            rule.setDocumentType(TYPE);
            rule.setPrefix("PR");
            rule.setPeriodType("MONTH");
            rule.setSequenceLength(6);
            rule.setFormatPattern("{PREFIX}-{TENANT}-{YYYY}{MM}-{SEQ}");
            when(rules.selectActive("T1", TYPE)).thenReturn(rule);
            when(rules.selectActive("T2", TYPE)).thenReturn(rule);
            var numbers = new FmDocumentNumberService(rules, new FmDocumentSequenceServiceImpl(mapper));
            var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
            tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);

            String initial = tx.execute(status -> {
                String number = next(numbers, "T1", "A01", "Asia/Taipei", "failed", BOUNDARY);
                status.setRollbackOnly();
                return number;
            });
            assertEquals("PR-A01-202701-000001", initial);
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM fm_document_sequence", Integer.class));

            var start = new CyclicBarrier(8);
            var issued = new ArrayList<Future<String>>();
            for (int i = 0; i < 8; i++) {
                String account = "user" + i;
                issued.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return tx.execute(status -> next(numbers, "T1", "A01", "Asia/Taipei", account, BOUNDARY));
                }));
            }
            var unique = new HashSet<String>();
            for (var issue : issued) {
                assertTrue(unique.add(issue.get(20, TimeUnit.SECONDS)));
            }
            for (int i = 1; i <= 8; i++) {
                assertTrue(unique.contains("PR-A01-202701-00000" + i));
            }
            assertEquals("PR-B01-202701-000001", tx.execute(status ->
                    next(numbers, "T2", "B01", "Asia/Taipei", "user9", BOUNDARY)));
            assertEquals("PR-A01-202612-000001", tx.execute(status ->
                    next(numbers, "T1", "A01", "Asia/Taipei", "user0", new Date(BOUNDARY.getTime() - 1))));
            assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM fm_document_sequence", Integer.class));
            String failed = tx.execute(status -> {
                String number = next(numbers, "T1", "A01", "Asia/Taipei", "failed", BOUNDARY);
                status.setRollbackOnly();
                return number;
            });
            assertEquals("PR-A01-202701-000009", failed);
            assertEquals(failed, tx.execute(status ->
                    next(numbers, "T1", "A01", "Asia/Taipei", "success", BOUNDARY)));
            assertEquals(1, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM fm_document_sequence WHERE TENANT_ID='T1'
                      AND DOCUMENT_TYPE='PURCHASE_REQUEST' AND PERIOD_KEY='202701'
                      AND CURRENT_NO=9 AND LOCK_VERSION=9 AND UUSERID='success'
                    """, Integer.class));
        }
    }

    private String next(FmDocumentNumberService service, String tenant, String code, String zone,
            String account, Date now) {
        try {
            return service.nextNumber(tenant, code, zone, TYPE, account, now);
        } catch (ServiceException error) {
            throw new AssertionError(error);
        }
    }
}

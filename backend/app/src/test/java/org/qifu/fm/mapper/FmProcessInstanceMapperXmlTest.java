package org.qifu.fm.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Reader;
import java.sql.Timestamp;
import java.util.HashMap;
import java.util.Map;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;

class FmProcessInstanceMapperXmlTest {

    @Test
    void loadsTenantScopedMonitorPageConditions() throws Exception {
        Configuration configuration = new Configuration();
        parse(configuration, "org/qifu/core/mapper/DB1Config.xml");
        parse(configuration, "org/qifu/fm/mapper/FmProcessInstanceMapper.xml");
        parse(configuration, "org/qifu/fm/mapper/FmFormDataMapper.xml");
        assertTrue(configuration.hasStatement(
                "org.qifu.fm.mapper.FmProcessInstanceMapper.findPage"));
        assertTrue(configuration.hasStatement(
                "org.qifu.fm.mapper.FmProcessInstanceMapper.count"));
        assertTrue(configuration.hasStatement(
                "org.qifu.fm.mapper.FmFormDataMapper.insert"));
    }

    @Test
    void historyFiltersMustMatchOneActionByTheCurrentUser() throws Exception {
        var dataSource = new UnpooledDataSource("org.h2.Driver", "jdbc:h2:mem:;MODE=MariaDB", "sa", "");
        var configuration = new Configuration(new Environment(
                "test", new JdbcTransactionFactory(), dataSource));
        parse(configuration, "org/qifu/core/mapper/DB1Config.xml");
        parse(configuration, "org/qifu/fm/mapper/FmProcessInstanceMapper.xml");
        try (var session = new SqlSessionFactoryBuilder().build(configuration).openSession();
                var sql = session.getConnection().createStatement()) {
            sql.execute("""
                    CREATE TABLE fm_process_instance (tenant_id VARCHAR, process_instance_id VARCHAR,
                        form_data_id VARCHAR, process_def_id VARCHAR, initiator_account VARCHAR,
                        business_key VARCHAR, document_number VARCHAR, instance_status VARCHAR,
                        start_date TIMESTAMP, end_date TIMESTAMP);
                    CREATE TABLE fm_form_data (tenant_id VARCHAR, form_data_id VARCHAR,
                        form_id VARCHAR, owner_account VARCHAR);
                    CREATE TABLE fm_form_def (tenant_id VARCHAR, form_id VARCHAR, form_name VARCHAR);
                    CREATE TABLE fm_process_def (tenant_id VARCHAR, process_def_id VARCHAR, process_name VARCHAR);
                    CREATE TABLE fm_task_action (tenant_id VARCHAR, process_instance_id VARCHAR,
                        actor_account VARCHAR, task_id VARCHAR, action_type VARCHAR, outcome VARCHAR,
                        action_date TIMESTAMP, oid VARCHAR);
                    INSERT INTO fm_process_def VALUES ('T','D','Request');
                    INSERT INTO fm_form_data VALUES ('T','F','form','owner');
                    INSERT INTO fm_process_instance
                        (tenant_id, process_instance_id, form_data_id, process_def_id, initiator_account)
                        VALUES ('T','P','F','D','proxy');
                    INSERT INTO fm_task_action VALUES
                        ('T','P','reviewer','1','RETURN','RETURNED','2026-12-01','a'),
                        ('T','P','other','2','APPROVE','APPROVED','2026-12-05','b'),
                        ('T','P','reviewer','3','APPROVE','APPROVED','2026-12-10','c');
                    """);
            var mapper = session.getMapper(FmProcessInstanceMapper.class);
            var params = new HashMap<String, Object>(Map.of(
                    "tenantId", "T", "account", "reviewer", "limit", 20, "offset", 0));
            var row = mapper.selectUserHistory(params).get(0);
            assertEquals("owner", row.getOwnerAccount());
            assertEquals("proxy", row.getInitiatorAccount());
            params.put("outcome", "APPROVE");
            assertHistorySize(mapper, params, 1);
            params.put("actionStartDate", Timestamp.valueOf("2026-12-05 00:00:00"));
            params.put("actionEndDate", Timestamp.valueOf("2026-12-06 00:00:00"));
            assertHistorySize(mapper, params, 0);
            params.remove("outcome");
            assertHistorySize(mapper, params, 0);
            params.put("actionStartDate", Timestamp.valueOf("2026-12-01 00:00:00"));
            params.put("actionEndDate", Timestamp.valueOf("2026-12-10 00:00:00"));
            assertHistorySize(mapper, params, 1);
            params.put("outcome", "APPROVED");
            assertHistorySize(mapper, params, 0);
            params.remove("actionEndDate");
            assertHistorySize(mapper, params, 1);
            params.put("account", "owner");
            assertHistorySize(mapper, params, 0);
            params.remove("actionStartDate");
            params.remove("outcome");
            assertHistorySize(mapper, params, 1);
        }
    }

    private void assertHistorySize(FmProcessInstanceMapper mapper, Map<String, Object> params, int expected) {
        assertEquals(expected, mapper.countUserHistory(params));
        assertEquals(expected, mapper.selectUserHistory(params).size());
    }

    private void parse(Configuration configuration, String resource) throws Exception {
        try (Reader reader = Resources.getResourceAsReader(resource)) {
            new XMLMapperBuilder(reader, configuration, resource,
                    configuration.getSqlFragments()).parse();
        }
    }
}

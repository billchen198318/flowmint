package org.qifu.fm.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.exceptions.PersistenceException;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.defaults.DefaultSqlSessionFactory;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;

class FmDesignerMasterLockTest {
    @Test
    void concurrentEditorsMustRereadCommittedMasterAfterLock() throws Exception {
        var db = new JdbcDataSource();
        db.setURL("jdbc:h2:mem:designerLocks;MODE=MariaDB;LOCK_TIMEOUT=250");
        var config = new Configuration(new Environment("test", new JdbcTransactionFactory(), db));
        for (String resource : new String[] { "org/qifu/core/mapper/DB1Config.xml",
                "org/qifu/fm/mapper/FmFormDefMapper.xml", "org/qifu/fm/mapper/FmProcessDefMapper.xml" }) {
            try (var reader = Resources.getResourceAsReader(resource)) {
                new XMLMapperBuilder(reader, config, resource, config.getSqlFragments()).parse();
            }
        }
        var sessions = new DefaultSqlSessionFactory(config);
        try (var a = sessions.openSession(); var b = sessions.openSession();
                var sql = a.getConnection().createStatement()) {
            for (String table : new String[] { "fm_form_def", "fm_process_def" }) {
                sql.execute("CREATE TABLE " + table + " (OID VARCHAR PRIMARY KEY, TENANT_ID VARCHAR,"
                        + " FORM_ID VARCHAR, FORM_CODE VARCHAR, FORM_NAME VARCHAR, PROCESS_DEF_ID VARCHAR,"
                        + " PROCESS_KEY VARCHAR, PROCESS_NAME VARCHAR, CATEGORY VARCHAR, PROCESS_SORT_ORDER INT,"
                        + " DOCUMENT_TYPE VARCHAR, CURRENT_VERSION_NO INT, STATUS VARCHAR, DESCRIPTION VARCHAR,"
                        + " CUSERID VARCHAR, CDATE TIMESTAMP, UUSERID VARCHAR, UDATE TIMESTAMP)");
                sql.execute("INSERT INTO " + table + " (OID, DESCRIPTION) VALUES ('m', 'initial')");
            }
            a.commit(true);
            var forms = b.getMapper(FmFormDefMapper.class);
            var processes = b.getMapper(FmProcessDefMapper.class);
            assertEquals("initial", forms.selectForUpdate("m").getDescription());
            assertEquals("initial", processes.selectForUpdate("m").getDescription());
            b.commit(true);
            a.getMapper(FmFormDefMapper.class).selectForUpdate("m");
            a.getMapper(FmProcessDefMapper.class).selectForUpdate("m");
            assertThrows(PersistenceException.class, () -> forms.selectForUpdate("m"));
            b.rollback(true);
            assertThrows(PersistenceException.class, () -> processes.selectForUpdate("m"));
            b.rollback(true);
            sql.executeUpdate("UPDATE fm_form_def SET DESCRIPTION='A'");
            sql.executeUpdate("UPDATE fm_process_def SET DESCRIPTION='A'");
            a.commit(true);
            assertEquals("A", forms.selectForUpdate("m").getDescription());
            assertEquals("A", processes.selectForUpdate("m").getDescription());
            b.rollback(true);
        }
    }
}

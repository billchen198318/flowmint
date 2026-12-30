package org.qifu.fm.domain.attachment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.qifu.base.exception.ServiceException;
import org.qifu.core.model.User;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.domain.tenant.FmTenantAccessGuard;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

class FmAttachmentTabIsolationTest {

    @TempDir
    Path directory;

    private JdbcTemplate jdbc;
    private TransactionTemplate transaction;
    private FmAttachmentStorageService storage;
    private FmAttachmentBindingService binding;
    private final Date now = new Date();

    @ParameterizedTest
    @CsvSource({"A,B", "B,A"})
    void sameAccountBindsOnlyItsOwnBatch(String first, String second) throws Exception {
        try (var source = new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MariaDB", true)) {
            jdbc = new JdbcTemplate(source);
            transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
            storage = new FmAttachmentStorageService(directory, 1024);
            binding = new FmAttachmentBindingService(new NamedParameterJdbcTemplate(jdbc),
                    storage, new ObjectMapper());
            createTables();
            upload("A");
            upload("B");

            assertThrows(ServiceException.class, () -> submit(first, second));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM fm_attachment", Integer.class));
            assertState(first, "OPEN", "TEMPORARY");
            assertState(second, "OPEN", "TEMPORARY");

            submit(first, first);
            assertBound(first);
            assertState(second, "OPEN", "TEMPORARY");
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM fm_attachment", Integer.class));
            submit(second, second);
            assertBound(first);
            assertBound(second);
            assertThrows(ServiceException.class, () -> submit(first, first));
            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM fm_attachment", Integer.class));
        }
    }

    @ParameterizedTest
    @CsvSource({"datagrid", "editgrid"})
    void downloadOnlySurvivingRow(String type) throws Exception {
        try (var source = new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MariaDB", true);
                var users = mockStatic(UserUtils.class)) {
            jdbc = new JdbcTemplate(source);
            transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
            storage = new FmAttachmentStorageService(directory, 1024);
            var named = new NamedParameterJdbcTemplate(jdbc);
            binding = new FmAttachmentBindingService(named, storage, new ObjectMapper());
            createTables();
            jdbc.execute("CREATE TABLE fm_form_data (TENANT_ID VARCHAR, FORM_DATA_ID VARCHAR, OWNER_ACCOUNT VARCHAR)");
            jdbc.execute("INSERT INTO fm_form_data VALUES ('QA','data','user')");
            jdbc.execute("""
                    CREATE TABLE fm_process_instance (TENANT_ID VARCHAR, FORM_DATA_ID VARCHAR,
                        INITIATOR_ACCOUNT VARCHAR, PROCESS_INSTANCE_ID VARCHAR,
                        PROCESS_DEF_ID VARCHAR, PROCESS_VERSION_NO INT)
                    """);
            upload("a");
            addFile("a", "b");
            addFile("a", "c");
            jdbc.update("UPDATE fm_attachment_upload_file SET FILE_STATUS='DELETED' WHERE OID='a'");
            String schema = """
                    {"components":[{"type":"%s","key":"items","components":[
                      {"type":"file","key":"proof","multiple":true}]}]}
                    """.formatted(type);
            transaction.executeWithoutResult(status -> binding.bind("QA", "session-a", "user",
                    "form", 1, "data", now, schema, Map.of("items",
                            List.of(Map.of("proof", List.of("file-b", "file-c"))))));
            var user = mock(User.class);
            when(user.getUsername()).thenReturn("user");
            users.when(UserUtils::getCurrentUser).thenReturn(user);
            var downloads = new FmAttachmentDownloadService(named, mock(FmTenantAccessGuard.class),
                    storage, null, new ObjectMapper(), null, null, null);
            assertThrows(ServiceException.class, () -> downloads.download("QA", "file-a"));
            assertArrayEquals(new byte[]{'b'}, downloads.download("QA", "file-b").content());
            assertArrayEquals(new byte[]{'c'}, downloads.download("QA", "file-c").content());
        }
    }

    private void upload(String tab) throws Exception {
        jdbc.update("""
                INSERT INTO fm_attachment_upload_session VALUES
                (?, 'QA', ?, 'user', 'form', 1, 'OPEN', DATEADD('HOUR', 1, CURRENT_TIMESTAMP), NULL, NULL)
                """, tab, "session-" + tab);
        addFile(tab, tab);
    }

    private void addFile(String tab, String id) throws Exception {
        var file = storage.storeTemporary("QA", "session-" + tab,
                new ByteArrayInputStream(id.getBytes(java.nio.charset.StandardCharsets.UTF_8)), 1);
        jdbc.update("""
                INSERT INTO fm_attachment_upload_file VALUES
                (?, 'QA', ?, ?, 'proof', ?, 'same.txt', 'text/plain', ?, ?, 'CLEAN',
                 'TEMPORARY', CURRENT_TIMESTAMP, NULL, NULL)
                """, id, "session-" + tab, "file-" + id, file.fileOid(), file.size(), file.sha256());
    }

    private void submit(String tab, String reference) {
        transaction.executeWithoutResult(status -> binding.bind("QA", "session-" + tab,
                "user", "form", 1, "data-" + tab, now, """
                {"components":[{"key":"proof","type":"file"}]}
                """, Map.of("proof", List.of("file-" + reference))));
    }

    private void assertState(String tab, String sessionStatus, String fileStatus) {
        assertEquals(sessionStatus, jdbc.queryForObject(
                "SELECT SESSION_STATUS FROM fm_attachment_upload_session WHERE OID=?", String.class, tab));
        assertEquals(fileStatus, jdbc.queryForObject(
                "SELECT FILE_STATUS FROM fm_attachment_upload_file WHERE OID=?", String.class, tab));
    }

    private void assertBound(String tab) throws Exception {
        assertState(tab, "BOUND", "BOUND");
        String oid = jdbc.queryForObject("""
                SELECT FILE_OID FROM fm_attachment WHERE FORM_DATA_ID=? AND ATTACHMENT_ID=?
                  AND FIELD_KEY='proof' AND STATUS='ACTIVE'
                """, String.class, "data-" + tab, "file-" + tab);
        assertArrayEquals(tab.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                storage.readFormal("QA", oid, now));
    }

    private void createTables() {
        jdbc.execute("""
                CREATE TABLE fm_attachment_upload_session (
                    OID VARCHAR PRIMARY KEY, TENANT_ID VARCHAR, UPLOAD_SESSION_ID VARCHAR,
                    OWNER_ACCOUNT VARCHAR, FORM_ID VARCHAR, FORM_VERSION_NO INT,
                    SESSION_STATUS VARCHAR, EXPIRES_DATE TIMESTAMP, UUSERID VARCHAR, UDATE TIMESTAMP)
                """);
        jdbc.execute("""
                CREATE TABLE fm_attachment_upload_file (
                    OID VARCHAR PRIMARY KEY, TENANT_ID VARCHAR, UPLOAD_SESSION_ID VARCHAR,
                    ATTACHMENT_ID VARCHAR, FIELD_KEY VARCHAR, FILE_OID VARCHAR, FILE_NAME VARCHAR,
                    CONTENT_TYPE VARCHAR, FILE_SIZE BIGINT, CONTENT_SHA256 VARCHAR, SCAN_STATUS VARCHAR,
                    FILE_STATUS VARCHAR, CDATE TIMESTAMP, UUSERID VARCHAR, UDATE TIMESTAMP)
                """);
        jdbc.execute("""
                CREATE TABLE fm_attachment (
                    OID VARCHAR PRIMARY KEY, TENANT_ID VARCHAR, ATTACHMENT_ID VARCHAR,
                    FORM_DATA_ID VARCHAR, FIELD_KEY VARCHAR, FILE_OID VARCHAR, FILE_NAME VARCHAR,
                    CONTENT_TYPE VARCHAR, FILE_SIZE BIGINT, CONTENT_SHA256 VARCHAR, STATUS VARCHAR,
                    CUSERID VARCHAR, CDATE TIMESTAMP)
                """);
    }
}

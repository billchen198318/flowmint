package org.qifu.fm.domain.attachment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskQuery;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.model.User;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.domain.form.FmFormDesignValidator;
import org.qifu.fm.domain.tenant.FmTenantAccessGuard;
import org.qifu.fm.domain.tenant.FmTenantStatusGuard;
import org.qifu.fm.dto.view.FmFormSnapshotView;
import org.qifu.fm.entity.FmFormSnapshot;
import org.qifu.fm.entity.FmFormData;
import org.qifu.fm.entity.FmFormDef;
import org.qifu.fm.entity.FmFormVersion;
import org.qifu.fm.entity.FmProcessDef;
import org.qifu.fm.entity.FmProcessInstance;
import org.qifu.fm.entity.FmTenantAccount;
import org.qifu.fm.logic.IFmParallelAddSignRuntimeLogicService;
import org.qifu.fm.mapper.FmFormSnapshotMapper;
import org.qifu.fm.mapper.FmProcessInstanceMapper;
import org.qifu.fm.service.IFmFormDataService;
import org.qifu.fm.service.IFmFormDefService;
import org.qifu.fm.service.IFmFormVersionService;
import org.qifu.fm.service.IFmProcessDefService;
import org.qifu.fm.service.IFmTaskActionService;
import org.qifu.fm.service.IFmTenantAccountService;
import org.qifu.fm.service.impl.FmFormSnapshotServiceImpl;
import org.springframework.core.io.ClassPathResource;
import org.qifu.fm.logic.impl.FmRequestTrackingLogicServiceImpl;
import org.qifu.fm.service.IFmFormSnapshotService;
import org.qifu.fm.service.IFmProcessInstanceService;
import org.qifu.fm.service.IFmTaskParallelAddSignMemberService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import tools.jackson.databind.ObjectMapper;

class FmAttachmentContainerPolicyTest {
    @TempDir
    Path directory;
    private final ObjectMapper mapper = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void fileKeysMustBeUniqueEvenWhenInputFlagIsOff(boolean input) throws Exception {
        var schema = mapper.readTree("""
                {"display":"form","components":[
                  {"type":"container","key":"general","components":[{"type":"file","key":"proof"}]},
                  {"type":"container","key":"payroll","components":[{"type":"file","key":"proof","input":%s}]}
                ]}
                """.formatted(input));
        var validator = new FmFormDesignValidator();
        assertThrows(ServiceException.class, () -> validator.validate(schema, mapper.readTree("{}")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"proof", "salaryProof"})
    void taskAndHistoryDenyAmbiguousKeysButKeepSnapshotPaths(String hiddenKey) throws Exception {
        try (var source = new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MariaDB", true);
                var users = mockStatic(UserUtils.class)) {
            var jdbc = new JdbcTemplate(source);
            var storage = new FmAttachmentStorageService(directory, 1024);
            String policy = """
                    {"default":"READ","fields":{"general.proof":"READ","payroll.%s":"HIDDEN"}}
                    """.formatted(hiddenKey);
            jdbc.execute("CREATE TABLE fm_form_data AS SELECT 'T' TENANT_ID,'F' FORM_DATA_ID,'owner' OWNER_ACCOUNT");
            jdbc.execute("""
                    CREATE TABLE fm_process_instance AS SELECT 'T' TENANT_ID,'F' FORM_DATA_ID,
                        'owner' INITIATOR_ACCOUNT,'P' PROCESS_INSTANCE_ID,'def' PROCESS_DEF_ID,1 PROCESS_VERSION_NO
                    """);
            jdbc.execute("""
                    CREATE TABLE fm_task_form_rule (TENANT_ID VARCHAR, PROCESS_DEF_ID VARCHAR,
                        PROCESS_VERSION_NO INT, TASK_DEF_KEY VARCHAR, FIELD_POLICY VARCHAR)
                    """);
            jdbc.update("INSERT INTO fm_task_form_rule VALUES ('T','def',1,'review',?)", policy);
            jdbc.execute("""
                    CREATE TABLE fm_attachment (OID VARCHAR, TENANT_ID VARCHAR, FORM_DATA_ID VARCHAR,
                        FIELD_KEY VARCHAR, ATTACHMENT_ID VARCHAR, FILE_OID VARCHAR, FILE_NAME VARCHAR,
                        CONTENT_TYPE VARCHAR, FILE_SIZE BIGINT, CDATE TIMESTAMP, STATUS VARCHAR, CONTENT_SHA256 VARCHAR)
                    """);
            addFile(jdbc, storage, "proof", "public", (byte) 1);
            addFile(jdbc, storage, hiddenKey, "private", (byte) 2);
            var reviewer = mock(User.class);
            when(reviewer.getUsername()).thenReturn("reviewer");
            users.when(UserUtils::getCurrentUser).thenReturn(reviewer);
            var tasks = mock(TaskService.class);
            var query = mock(TaskQuery.class, org.mockito.Mockito.RETURNS_SELF);
            var task = mock(Task.class);
            when(tasks.createTaskQuery()).thenReturn(query);
            when(task.getProcessInstanceId()).thenReturn("P");
            when(task.getTaskDefinitionKey()).thenReturn("review");
            when(query.singleResult()).thenReturn(task);
            when(query.listPage(0, 1)).thenReturn(List.of(task));
            var processes = mock(IFmProcessInstanceService.class);
            when(processes.signedFieldPolicies(anyMap())).thenReturn(List.of());
            var members = mock(IFmTaskParallelAddSignMemberService.class);
            when(members.selectListByParams(anyMap())).thenReturn(result(List.of()));
            var service = new FmAttachmentDownloadService(new NamedParameterJdbcTemplate(jdbc),
                    mock(FmTenantAccessGuard.class), storage, tasks, mapper, null, members, processes);
            boolean ambiguous = hiddenKey.equals("proof");
            var expected = ambiguous ? List.of() : List.of("public");
            assertEquals(expected, service.listByTask("T", "task").stream().map(a -> a.attachmentId()).toList());
            checkDownloads(service, ambiguous);

            when(query.listPage(0, 1)).thenReturn(List.of());
            when(processes.signedFieldPolicies(anyMap())).thenReturn(List.of(policy));
            assertEquals(expected, service.listByProcess("T", "P").stream().map(a -> a.attachmentId()).toList());
            checkDownloads(service, ambiguous);
            checkSnapshot(hiddenKey);

            when(reviewer.getUsername()).thenReturn("owner");
            assertArrayEquals(new byte[]{1}, service.download("T", "public").content());
            assertArrayEquals(new byte[]{2}, service.download("T", "private").content());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"HIDDEN", "READ"})
    void laterHrUploadUsesManagersSignedPolicyAndPreservesEarlierSnapshot(String access) throws Exception {
        try (var source = new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MariaDB", true);
                var users = mockStatic(UserUtils.class)) {
            var jdbc = new JdbcTemplate(source);
            var storage = new FmAttachmentStorageService(directory, 1024);
            jdbc.execute("CREATE TABLE fm_form_data AS SELECT 'T' TENANT_ID,'F' FORM_DATA_ID,'owner' OWNER_ACCOUNT");
            jdbc.execute("""
                    CREATE TABLE fm_process_instance AS SELECT 'T' TENANT_ID,'F' FORM_DATA_ID,
                        'owner' INITIATOR_ACCOUNT,'P' PROCESS_INSTANCE_ID,'def' PROCESS_DEF_ID,1 PROCESS_VERSION_NO
                    """);
            jdbc.execute("""
                    CREATE TABLE fm_attachment (OID VARCHAR, TENANT_ID VARCHAR, FORM_DATA_ID VARCHAR,
                        FIELD_KEY VARCHAR, ATTACHMENT_ID VARCHAR, FILE_OID VARCHAR, FILE_NAME VARCHAR,
                        CONTENT_TYPE VARCHAR, FILE_SIZE BIGINT, CDATE TIMESTAMP, STATUS VARCHAR, CONTENT_SHA256 VARCHAR)
                    """);
            jdbc.execute("""
                    CREATE TABLE fm_task_form_rule (TENANT_ID VARCHAR, PROCESS_DEF_ID VARCHAR,
                        PROCESS_VERSION_NO INT, TASK_DEF_KEY VARCHAR, FIELD_POLICY VARCHAR)
                    """);
            jdbc.execute("""
                    CREATE TABLE fm_task_action (TENANT_ID VARCHAR, PROCESS_INSTANCE_ID VARCHAR,
                        TASK_DEF_KEY VARCHAR, TASK_ID VARCHAR, ACTOR_ACCOUNT VARCHAR, ACTION_TYPE VARCHAR)
                    """);
            jdbc.execute("""
                    CREATE TABLE fm_form_snapshot (OID VARCHAR, TENANT_ID VARCHAR, FORM_SNAPSHOT_ID VARCHAR,
                        FORM_DATA_ID VARCHAR, PROCESS_INSTANCE_ID VARCHAR, TASK_ID VARCHAR, ACTION_TYPE VARCHAR,
                        FORM_VERSION_NO INT, REVISION_NO INT, DATA_CONTENT VARCHAR, CONTENT_SHA256 VARCHAR,
                        SNAPSHOT_DATE TIMESTAMP, CUSERID VARCHAR, CDATE TIMESTAMP, UUSERID VARCHAR, UDATE TIMESTAMP)
                    """);
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setMapperLocations(new ClassPathResource("org/qifu/core/mapper/DB1Config.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmProcessInstanceMapper.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmFormSnapshotMapper.xml"));
            var session = new SqlSessionTemplate(factory.getObject());
            var processes = mock(IFmProcessInstanceService.class);
            when(processes.signedFieldPolicies(anyMap())).thenAnswer(call ->
                    session.getMapper(FmProcessInstanceMapper.class).signedFieldPolicies(call.getArgument(0)));
            var tasks = mock(TaskService.class);
            var query = mock(TaskQuery.class, org.mockito.Mockito.RETURNS_SELF);
            when(tasks.createTaskQuery()).thenReturn(query);
            var members = mock(IFmTaskParallelAddSignMemberService.class);
            when(members.selectListByParams(anyMap())).thenReturn(result(List.of()));
            var service = new FmAttachmentDownloadService(new NamedParameterJdbcTemplate(jdbc),
                    mock(FmTenantAccessGuard.class), storage, tasks, mapper, null, members, processes);
            var user = mock(User.class);
            users.when(UserUtils::getCurrentUser).thenReturn(user);
            when(user.getUsername()).thenReturn("manager");
            addFile(jdbc, storage, "proof", "public", (byte) 1);
            var before = Map.of("proof", List.of("public"));
            sign(jdbc, "manager", access, 1, mapper.writeValueAsString(before));
            assertEquals(List.of("public"), service.listByProcess("T", "P").stream()
                    .map(a -> a.attachmentId()).toList());
            addFile(jdbc, storage, "salary", "private", (byte) 2);
            var after = Map.of("proof", List.of("public"), "salary", List.of("private"));
            sign(jdbc, "hr", "EDIT", 2, mapper.writeValueAsString(after));
            var tracking = tracking(session, processes, tasks, mapper.writeValueAsString(after));
            var history = tracking.loadHistory("T", "P").getValue();
            assertEquals(after, history.currentFormData());
            assertEquals(List.of(before, after), history.snapshots().stream().map(FmFormSnapshotView::formData).toList());
            var both = List.of("public", "private");
            assertEquals("READ".equals(access) ? both : List.of("public"),
                    service.listByProcess("T", "P").stream().map(a -> a.attachmentId()).toList());
            assertArrayEquals(new byte[]{1}, service.download("T", "public").content());
            if ("READ".equals(access)) assertArrayEquals(new byte[]{2}, service.download("T", "private").content());
            else assertThrows(ServiceException.class, () -> service.download("T", "private"));
            when(user.getUsername()).thenReturn("hr");
            assertEquals(both, service.listByProcess("T", "P").stream().map(a -> a.attachmentId()).toList());
            assertArrayEquals(new byte[]{2}, service.download("T", "private").content());
            when(user.getUsername()).thenReturn("outsider");
            assertThrows(ServiceException.class, () -> tracking.loadHistory("T", "P"));
            assertThrows(ServiceException.class, () -> service.listByProcess("T", "P"));
            assertThrows(ServiceException.class, () -> service.download("T", "private"));
        }
    }

    private void sign(JdbcTemplate jdbc, String actor, String access, int revision, String data) {
        jdbc.update("INSERT INTO fm_task_form_rule VALUES ('T','def',1,?,?)", actor, """
                {"default":"READ","fields":{"salary":"%s"}}
                """.formatted(access));
        jdbc.update("INSERT INTO fm_task_action VALUES ('T','P',?,?,?,'APPROVE')", actor, actor, actor);
        jdbc.update("""
                INSERT INTO fm_form_snapshot (TENANT_ID, FORM_DATA_ID, PROCESS_INSTANCE_ID, TASK_ID,
                    ACTION_TYPE, REVISION_NO, DATA_CONTENT, SNAPSHOT_DATE)
                VALUES ('T','F','P',?,'APPROVE',?,?,?)
                """, actor, revision, data, new Date(revision * 1000L));
    }

    private FmRequestTrackingLogicServiceImpl tracking(SqlSessionTemplate session,
            IFmProcessInstanceService processes, TaskService tasks, String data) {
        var accounts = mock(IFmTenantAccountService.class);
        when(accounts.selectListByParams(anyMap())).thenReturn(result(List.of(new FmTenantAccount())));
        var process = new FmProcessInstance();
        process.setTenantId("T");
        process.setProcessInstanceId("P");
        process.setProcessDefId("def");
        process.setFormDataId("F");
        process.setInitiatorAccount("owner");
        when(processes.selectListByParams(anyMap())).thenReturn(result(List.of(process)));
        var defs = mock(IFmProcessDefService.class);
        when(defs.selectListByParams(anyMap())).thenReturn(result(List.of(new FmProcessDef())));
        var forms = mock(IFmFormDataService.class);
        var form = new FmFormData();
        form.setOwnerAccount("owner");
        form.setFormId("form");
        form.setFormVersionNo(1);
        form.setDataContent(data);
        when(forms.selectListByParams(anyMap())).thenReturn(result(List.of(form)));
        var formDefs = mock(IFmFormDefService.class);
        when(formDefs.selectListByParams(anyMap())).thenReturn(result(List.of(new FmFormDef())));
        var versions = mock(IFmFormVersionService.class);
        when(versions.selectListByParams(anyMap())).thenReturn(result(List.of(new FmFormVersion())));
        var actions = mock(IFmTaskActionService.class);
        when(actions.selectListByParams(Map.of("tenantId", "T", "processInstanceId", "P"),
                "ACTION_DATE", "ASC")).thenReturn(result(List.of()));
        var parallel = mock(IFmParallelAddSignRuntimeLogicService.class);
        when(parallel.processDetails("T", "P")).thenReturn(result(List.of()));
        var snapshots = new FmFormSnapshotServiceImpl(session.getMapper(FmFormSnapshotMapper.class));
        return new FmRequestTrackingLogicServiceImpl(tasks, null, null, accounts, mock(FmTenantStatusGuard.class),
                processes, defs, null, forms, null, formDefs, versions, actions, snapshots, null, null, null,
                parallel, mapper, null, null);
    }

    private void checkDownloads(FmAttachmentDownloadService service, boolean ambiguous) throws Exception {
        assertThrows(ServiceException.class, () -> service.download("T", "private"));
        if (ambiguous) assertThrows(ServiceException.class, () -> service.download("T", "public"));
        else assertArrayEquals(new byte[]{1}, service.download("T", "public").content());
    }

    private void checkSnapshot(String hiddenKey) throws Exception {
        var data = Map.of("general", Map.of("proof", List.of("public")),
                "payroll", Map.of(hiddenKey, List.of("private")));
        var snapshot = new FmFormSnapshot();
        snapshot.setDataContent(mapper.writeValueAsString(data));
        var snapshots = mock(IFmFormSnapshotService.class);
        when(snapshots.selectListByParams(Map.of("tenantId", "T", "processInstanceId", "P"),
                "SNAPSHOT_DATE", "ASC")).thenReturn(result(List.of(snapshot)));
        var tracking = new FmRequestTrackingLogicServiceImpl(null, null, null, null, null, null,
                null, null, null, null, null, null, null, snapshots, null, null, null, null, mapper, null, null);
        List<FmFormSnapshotView> views = ReflectionTestUtils.invokeMethod(tracking, "snapshots", "T", "P");
        assertEquals(data, views.getFirst().formData());
    }

    private void addFile(JdbcTemplate jdbc, FmAttachmentStorageService storage, String key, String id,
            byte content) throws Exception {
        var now = new Date();
        var file = storage.storeTemporary("T", "session", new ByteArrayInputStream(new byte[]{content}), 1);
        storage.promote("T", "session", file.fileOid(), now);
        jdbc.update("INSERT INTO fm_attachment VALUES (?, 'T','F',?,?,?,'same.txt','text/plain',1,?,'ACTIVE',?)",
                id, key, id, file.fileOid(), now, file.sha256());
    }

    private static <T> DefaultResult<T> result(T value) {
        var result = new DefaultResult<T>();
        result.setValue(value);
        return result;
    }
}

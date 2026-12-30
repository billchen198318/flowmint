package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.util.ReflectionTestUtils.setField;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.flowable.engine.ProcessEngine;
import org.flowable.spring.SpringProcessEngineConfiguration;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.model.User;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.domain.attachment.FmAttachmentBindingService;
import org.qifu.fm.domain.runtime.FmFormSubmissionValidator;
import org.qifu.fm.domain.runtime.FmTaskActionHookExecutor;
import org.qifu.fm.domain.runtime.FmTaskFieldPolicyValidator;
import org.qifu.fm.domain.tenant.FmTenantStatusGuard;
import org.qifu.fm.dto.command.FmTaskActionRequest;
import org.qifu.fm.entity.FmEmployee;
import org.qifu.fm.entity.FmFormVersion;
import org.qifu.fm.entity.FmProcessInstance;
import org.qifu.fm.entity.FmTaskAssignmentSnapshot;
import org.qifu.fm.entity.FmTaskFormRule;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.entity.FmTenantAccount;
import org.qifu.fm.mapper.FmFormDataMapper;
import org.qifu.fm.mapper.FmFormSnapshotMapper;
import org.qifu.fm.mapper.FmTaskActionMapper;
import org.qifu.fm.service.IFmEmployeeService;
import org.qifu.fm.service.IFmFormVersionService;
import org.qifu.fm.service.IFmProcessInstanceService;
import org.qifu.fm.service.IFmTaskAssignmentSnapshotService;
import org.qifu.fm.service.IFmTaskFormRuleService;
import org.qifu.fm.service.IFmTaskPolicyService;
import org.qifu.fm.service.IFmTenantAccountService;
import org.qifu.fm.service.impl.FmFormDataServiceImpl;
import org.qifu.fm.service.impl.FmFormSnapshotServiceImpl;
import org.qifu.fm.service.impl.FmTaskActionServiceImpl;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

class FmTaskApprovalRestartTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void restartAtCommitBoundary(boolean committed, @TempDir Path dir) throws Exception {
        var log = dir.resolve("worker.log");
        var child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), Worker.class.getName(),
                dir.toString(), Boolean.toString(committed))
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(child.waitFor(90, TimeUnit.SECONDS), "Approval worker timed out");
            assertEquals(committed ? 52 : 51, child.exitValue(), () -> {
                try {
                    String text = Files.readString(log);
                    return text.substring(Math.max(0, text.length() - 2400));
                } catch (Exception ex) {
                    return ex.toString();
                }
            });
        } finally {
            if (child.isAlive()) child.destroyForcibly().waitFor();
        }
        var ids = Files.readAllLines(dir.resolve("ids"));
        try (var app = new App(dir)) {
            app.bind(ids.getFirst(), ids.getLast());
            app.check(committed);
            if (!committed) {
                app.tx.executeWithoutResult(status -> app.approve());
                app.check(true);
            }
            var rejected = assertThrows(ServiceException.class,
                    () -> app.tx.executeWithoutResult(status -> app.approve()));
            assertTrue(rejected.getMessage().contains("已處理"));
            app.check(true);
        }
    }

    // Only the disposable worker JVM runs this entry point. Skip shutdown hooks and JDBC cleanup.
    public static class Worker {
        public static void main(String[] args) throws Exception {
            Path dir = Path.of(args[0]);
            boolean after = Boolean.parseBoolean(args[1]);
            try (var app = new App(dir)) {
                app.seed();
                Files.write(dir.resolve("ids"), List.of(app.pid, app.task));
                app.tx.executeWithoutResult(status -> {
                    app.approve();
                    app.check(true);
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override public void beforeCommit(boolean readOnly) {
                            if (!after) Runtime.getRuntime().halt(51);
                        }
                        @Override public void afterCommit() {
                            if (after) Runtime.getRuntime().halt(52);
                        }
                    });
                });
            }
        }
    }

    static class App implements AutoCloseable {
        final ProcessEngine engine;
        final JdbcTemplate jdbc;
        final TransactionTemplate tx;
        final FmTaskRuntimeLogicServiceImpl logic = mock(FmTaskRuntimeLogicServiceImpl.class, CALLS_REAL_METHODS);
        final java.sql.Connection keepAlive;
        String pid;
        String task;

        App(Path dir) throws Exception {
            this(new DriverManagerDataSource("jdbc:h2:file:" + dir.resolve("approval").toAbsolutePath()
                    + ";WRITE_DELAY=0", "sa", ""));
        }

        App(javax.sql.DataSource source) throws Exception {
            keepAlive = source.getConnection();
            jdbc = new JdbcTemplate(source);
            var manager = new DataSourceTransactionManager(source);
            tx = new TransactionTemplate(manager);
            var config = new SpringProcessEngineConfiguration();
            config.setDataSource(source);
            config.setTransactionManager(manager);
            config.setDatabaseSchemaUpdate("true");
            config.setAsyncExecutorActivate(false);
            engine = config.buildProcessEngine();
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setMapperLocations(new ClassPathResource("org/qifu/core/mapper/DB1Config.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmFormDataMapper.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmFormSnapshotMapper.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmTaskActionMapper.xml"));
            var session = new SqlSessionTemplate(factory.getObject());
            var forms = new FmFormDataServiceImpl(session.getMapper(FmFormDataMapper.class));
            var snapshots = new FmFormSnapshotServiceImpl(session.getMapper(FmFormSnapshotMapper.class));
            var actions = new FmTaskActionServiceImpl(session.getMapper(FmTaskActionMapper.class));
            setField(logic, "formDataService", forms);
            setField(logic, "auditLogicService", new FmRuntimeAuditLogicServiceImpl(
                    forms, snapshots, actions, null, null, null, null, null, null));
            setField(logic, "taskService", engine.getTaskService());
            setField(logic, "runtimeService", engine.getRuntimeService());
        }

        void seed() throws Exception {
            jdbc.execute("""
                    CREATE TABLE fm_form_data (oid VARCHAR PRIMARY KEY, tenant_id VARCHAR, form_data_id VARCHAR,
                        form_id VARCHAR, form_version_no INT, business_key VARCHAR, document_number VARCHAR,
                        idempotency_key VARCHAR, owner_account VARCHAR, owner_org_unit_id VARCHAR, data_content VARCHAR,
                        data_status VARCHAR, revision_no INT, lock_version INT, submitted_date TIMESTAMP,
                        cuserid VARCHAR, cdate TIMESTAMP, uuserid VARCHAR, udate TIMESTAMP)
                    """);
            jdbc.update("""
                    INSERT INTO fm_form_data (oid, tenant_id, form_data_id, form_id, form_version_no, business_key,
                        owner_account, data_content, data_status, revision_no, lock_version)
                    VALUES ('oid','T','F','review',1,'K','owner','{}','SUBMITTED',1,0)
                    """);
            jdbc.execute("""
                    CREATE TABLE fm_form_snapshot (oid VARCHAR PRIMARY KEY, tenant_id VARCHAR, form_snapshot_id VARCHAR,
                        form_data_id VARCHAR, process_instance_id VARCHAR, task_id VARCHAR, action_type VARCHAR,
                        form_version_no INT, revision_no INT, data_content VARCHAR, content_sha256 VARCHAR,
                        snapshot_date TIMESTAMP, cuserid VARCHAR, cdate TIMESTAMP, uuserid VARCHAR, udate TIMESTAMP)
                    """);
            jdbc.execute("""
                    CREATE TABLE fm_task_action (oid VARCHAR PRIMARY KEY, tenant_id VARCHAR, task_action_id VARCHAR,
                        process_instance_id VARCHAR, task_id VARCHAR, task_def_key VARCHAR, action_type VARCHAR,
                        outcome VARCHAR, actor_account VARCHAR, principal_account VARCHAR, form_snapshot_id VARCHAR,
                        assignment_snapshot_id VARCHAR, comment_text VARCHAR, reason VARCHAR, action_date TIMESTAMP,
                        cuserid VARCHAR, cdate TIMESTAMP, uuserid VARCHAR, udate TIMESTAMP)
                    """);
            engine.getRepositoryService().createDeployment().addString("review.bpmn20.xml", """
                    <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                        xmlns:flowable="http://flowable.org/bpmn" targetNamespace="fm">
                      <process id="review" isExecutable="true">
                        <startEvent id="start"/>
                        <sequenceFlow id="a" sourceRef="start" targetRef="sign"/>
                        <userTask id="sign" flowable:assignee="alice"/>
                        <sequenceFlow id="b" sourceRef="sign" targetRef="next"/>
                        <userTask id="next" flowable:assignee="bob"/>
                        <sequenceFlow id="c" sourceRef="next" targetRef="end"/>
                        <endEvent id="end"/>
                      </process>
                    </definitions>
                    """).deploy();
            var instance = engine.getRuntimeService().startProcessInstanceByKey("review", "K");
            bind(instance.getId(), engine.getTaskService().createTaskQuery().singleResult().getId());
            check(false);
        }

        void bind(String processId, String taskId) throws Exception {
            pid = processId;
            task = taskId;
            setField(logic, "tenantStatusGuard", mock(FmTenantStatusGuard.class));
            var employees = mock(IFmEmployeeService.class);
            var employee = new FmEmployee();
            employee.setAccount("alice");
            when(employees.selectListByParams(anyMap())).thenReturn(row(employee));
            setField(logic, "employeeService", employees);
            var accounts = mock(IFmTenantAccountService.class);
            when(accounts.selectListByParams(anyMap())).thenReturn(row(new FmTenantAccount()));
            setField(logic, "tenantAccountService", accounts);
            var processes = mock(IFmProcessInstanceService.class);
            var process = new FmProcessInstance();
            process.setTenantId("T");
            process.setProcessInstanceId(pid);
            process.setProcessDefId("review");
            process.setProcessVersionNo(1);
            process.setInstanceStatus("RUNNING");
            process.setFormDataId("F");
            process.setInitiatorAccount("owner");
            when(processes.selectListByParams(anyMap())).thenReturn(row(process));
            setField(logic, "processInstanceService", processes);
            var policies = mock(IFmTaskPolicyService.class);
            var policy = new FmTaskPolicy();
            policy.setTaskDefKey("sign");
            policy.setAssignmentMode("ASSIGNEE");
            when(policies.findByVersion("T", "review", 1)).thenReturn(List.of(policy));
            setField(logic, "taskPolicyService", policies);
            var assignments = mock(IFmTaskAssignmentSnapshotService.class);
            when(assignments.selectListByParams(anyMap(), anyString(), anyString()))
                    .thenReturn(row(new FmTaskAssignmentSnapshot()));
            setField(logic, "assignmentSnapshotService", assignments);
            var rules = mock(IFmTaskFormRuleService.class);
            var rule = new FmTaskFormRule();
            rule.setTaskDefKey("sign");
            rule.setFieldPolicy("""
                    {"default":"READ","fields":{"amount":"EDIT"}}
                    """);
            when(rules.findByVersion("T", "review", 1)).thenReturn(List.of(rule));
            setField(logic, "taskFormRuleService", rules);
            var versions = mock(IFmFormVersionService.class);
            var version = new FmFormVersion();
            version.setSchemaContent("""
                    {"components":[{"type":"number","key":"amount","label":"Amount","input":true}]}
                    """);
            when(versions.selectListByParams(anyMap())).thenReturn(row(version));
            setField(logic, "formVersionService", versions);
            var json = new tools.jackson.databind.ObjectMapper();
            setField(logic, "objectMapper", json);
            setField(logic, "formSubmissionValidator", new FmFormSubmissionValidator(json));
            setField(logic, "taskFieldPolicyValidator", new FmTaskFieldPolicyValidator(json));
            setField(logic, "attachmentBindingService", mock(FmAttachmentBindingService.class));
            setField(logic, "taskActionHookExecutor", mock(FmTaskActionHookExecutor.class));
        }

        private static <T> DefaultResult<List<T>> row(T value) {
            var result = new DefaultResult<List<T>>();
            result.setValue(List.of(value));
            return result;
        }

        void approve() {
            approve(null);
        }

        void approve(Map<String, Object> changes) {
            try (var users = mockStatic(UserUtils.class)) {
                var user = mock(User.class);
                when(user.getUsername()).thenReturn("alice");
                users.when(UserUtils::getCurrentUser).thenReturn(user);
                logic.action("T", new FmTaskActionRequest(task, "APPROVE", "review", null, null, 1, changes, null));
            }
        }

        void check(boolean applied) {
            check(applied, 1, "{}");
        }

        void check(boolean applied, int revision, String content) {
            int expected = applied ? 1 : 0;
            assertEquals(pid, engine.getRuntimeService().createProcessInstanceQuery()
                    .processInstanceBusinessKey("K").singleResult().getId());
            assertEquals(expected, jdbc.queryForObject("SELECT COUNT(*) FROM fm_task_action", Integer.class));
            assertEquals(expected, jdbc.queryForObject("SELECT COUNT(*) FROM fm_form_snapshot", Integer.class));
            assertEquals(expected, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM fm_task_action a JOIN fm_form_snapshot s
                      ON a.tenant_id=s.tenant_id AND a.form_snapshot_id=s.form_snapshot_id
                      AND a.process_instance_id=s.process_instance_id AND a.task_id=s.task_id
                    WHERE a.tenant_id='T' AND a.process_instance_id=? AND a.task_id=? AND a.actor_account='alice'
                      AND a.action_type='APPROVE' AND a.outcome='APPROVED' AND a.task_def_key='sign'
                      AND s.action_type='APPROVE' AND s.form_data_id='F' AND s.form_version_no=1
                      AND s.revision_no=? AND s.data_content=?
                    """, Integer.class, pid, task, revision, content));
            var open = engine.getTaskService().createTaskQuery().processInstanceId(pid).singleResult();
            assertEquals(applied ? "next" : "sign", open.getTaskDefinitionKey());
            assertEquals(applied ? "bob" : "alice", open.getAssignee());
            if (!applied) assertEquals(task, open.getId());
            assertEquals(expected, engine.getHistoryService().createHistoricTaskInstanceQuery()
                    .processInstanceId(pid).taskId(task).finished().count());
            assertEquals(expected, engine.getHistoryService().createHistoricTaskInstanceQuery()
                    .processInstanceId(pid).taskDefinitionKey("next").count());
        }

        @Override public void close() throws Exception {
            try {
                engine.close();
            } finally {
                keepAlive.close();
            }
        }
    }
}

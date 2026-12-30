package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.List;
import java.util.Map;

import org.flowable.engine.ProcessEngineConfiguration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.qifu.fm.domain.attachment.FmAttachmentBindingService;
import org.qifu.fm.domain.notification.FmNotificationPublisher;
import org.qifu.fm.domain.runtime.FmFormSubmissionValidator;
import org.qifu.fm.domain.runtime.FmTaskFieldPolicyValidator;
import org.qifu.fm.domain.runtime.FmTaskActionHookExecutor;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.model.User;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.domain.tenant.FmTenantStatusGuard;
import org.qifu.fm.dto.command.FmTaskActionRequest;
import org.qifu.fm.entity.FmEmployee;
import org.qifu.fm.entity.FmFormData;
import org.qifu.fm.entity.FmFormVersion;
import org.qifu.fm.entity.FmProcessInstance;
import org.qifu.fm.entity.FmTaskAssignmentSnapshot;
import org.qifu.fm.entity.FmTaskFormRule;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.entity.FmTenantAccount;
import org.qifu.fm.logic.IFmRuntimeAuditLogicService;
import org.qifu.fm.service.IFmEmployeeService;
import org.qifu.fm.service.IFmFormDataService;
import org.qifu.fm.service.IFmFormVersionService;
import org.qifu.fm.service.IFmProcessInstanceService;
import org.qifu.fm.service.IFmTaskAssignmentSnapshotService;
import org.qifu.fm.service.IFmTaskFormRuleService;
import org.qifu.fm.service.IFmTaskPolicyService;
import org.qifu.fm.service.IFmTenantAccountService;
import org.springframework.test.util.ReflectionTestUtils;

class FmTaskActionRaceTest {

    private static <T> DefaultResult<List<T>> row(T value) {
        var result = new DefaultResult<List<T>>();
        result.setValue(List.of(value));
        return result;
    }

    @ParameterizedTest
    @ValueSource(strings = {"APPROVE", "RETURN"})
    void onlyFirstDecisionSurvives(String winner) throws Exception {
        runRace(winner, false, false, null);
    }

    @ParameterizedTest
    @CsvSource({"alice,false", "bob,false", "alice,true", "bob,true"})
    void lastTwoParallelVotesJoinOnce(String firstVoter, boolean ends) throws Exception {
        runRace(firstVoter, true, ends, null);
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 300})
    void duplicateResubmissionProducesOneRevision(int secondAmount) throws Exception {
        runRace("first", false, false, secondAmount);
    }

    private void runRace(String winner, boolean parallel, boolean ends, Integer secondAmount) throws Exception {
        boolean resubmit = secondAmount != null;
        String url = "jdbc:h2:mem:decision-" + winner + ends + secondAmount + ";LOCK_TIMEOUT=10000";
        var engine = ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl(url)
                .setDatabaseSchemaUpdate("true")
                .setAsyncExecutorActivate(false)
                .buildProcessEngine();
        try (var pool = Executors.newFixedThreadPool(2)) {
            String sign = parallel ? """
                    <userTask id="sign" flowable:assignee="${voter}">
                      <multiInstanceLoopCharacteristics isSequential="false"
                          flowable:collection="voters" flowable:elementVariable="voter"/>
                    </userTask>
                    """ : "<userTask id='sign' flowable:assignee='alice'/>";
            String after = ends ? "<sequenceFlow id='b' sourceRef='sign' targetRef='end'/>" : """
                    <sequenceFlow id="b" sourceRef="sign" targetRef="next"/>
                    <userTask id="next"/>
                    <sequenceFlow id="d" sourceRef="next" targetRef="end"/>
                    """;
            engine.getRepositoryService().createDeployment().addString("review.bpmn20.xml", """
                    <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                        xmlns:flowable="http://flowable.org/bpmn" targetNamespace="fm">
                      <process id="review" isExecutable="true">
                        <startEvent id="start"/>
                        <sequenceFlow id="a" sourceRef="start" targetRef="sign"/>
                        %s%s
                        <userTask id="correction"/>
                        <sequenceFlow id="c" sourceRef="correction" targetRef="sign"/>

                        <endEvent id="end"/>
                      </process>
                    </definitions>
                    """.formatted(sign, after)).deploy();
            var runtime = engine.getRuntimeService();
            var pid = runtime.startProcessInstanceByKey("review", java.util.Map.of("voters", List.of("alice", "bob"))).getId();
            var tasks = engine.getTaskService();
            assertEquals(parallel ? 2L : 1L, tasks.createTaskQuery().processInstanceId(pid).count());
            var logic = mock(FmTaskRuntimeLogicServiceImpl.class, CALLS_REAL_METHODS);
            ReflectionTestUtils.setField(logic, "taskService", tasks);
            ReflectionTestUtils.setField(logic, "tenantStatusGuard", mock(FmTenantStatusGuard.class));
            var audit = mock(IFmRuntimeAuditLogicService.class);
            ReflectionTestUtils.setField(logic, "auditLogicService", audit);
            var employees = mock(IFmEmployeeService.class);
            when(employees.selectListByParams(anyMap())).thenAnswer(call -> {
                var employee = new FmEmployee();
                employee.setAccount((String) call.getArgument(0, java.util.Map.class).get("account"));
                return row(employee);
            });
            ReflectionTestUtils.setField(logic, "employeeService", employees);
            var accounts = mock(IFmTenantAccountService.class);
            when(accounts.selectListByParams(anyMap())).thenReturn(row(new FmTenantAccount()));
            ReflectionTestUtils.setField(logic, "tenantAccountService", accounts);
            var processes = mock(IFmProcessInstanceService.class);
            var process = new FmProcessInstance();
            process.setTenantId("T");
            process.setProcessInstanceId(pid);
            process.setProcessDefId("review");
            process.setProcessVersionNo(1);
            process.setInstanceStatus("RUNNING");
            when(processes.selectListByParams(anyMap())).thenReturn(row(process));
            ReflectionTestUtils.setField(logic, "processInstanceService", processes);
            var policies = mock(IFmTaskPolicyService.class);
            var policy = new FmTaskPolicy();
            policy.setTaskDefKey("sign");
            policy.setTenantId("T");
            policy.setProcessDefId("review");
            policy.setProcessVersionNo(1);
            policy.setAllowReturn("Y");
            var correction = new FmTaskPolicy();
            correction.setTaskDefKey("correction");
            correction.setAssignmentMode("APPLICANT_CORRECTION");
            process.setFormDataId("F");
            when(policies.findByVersion("T", "review", 1)).thenReturn(List.of(policy, correction));
            ReflectionTestUtils.setField(logic, "taskPolicyService", policies);
            var forms = mock(IFmFormDataService.class);
            var data = new FmFormData();
            data.setRevisionNo(1);
            data.setOwnerAccount("owner");
            data.setBusinessKey("K");
            data.setDataContent("{}");
            process.setInitiatorAccount("owner");
            policy.setAssignmentMode(parallel ? "ALL" : "ASSIGNEE");
            if (resubmit) {
                policy.setAssignmentMode("APPLICANT_CORRECTION");
                data.setOwnerAccount("alice");
                process.setInitiatorAccount("alice");
                data.setDataStatus("RETURNED");
                data.setDataContent("{\"amount\":100}");
            }
            var notifications = mock(FmNotificationPublisher.class);
            ReflectionTestUtils.setField(logic, "notificationPublisher", notifications);
            ReflectionTestUtils.setField(logic, "objectMapper", new tools.jackson.databind.ObjectMapper());
            ReflectionTestUtils.setField(logic, "taskActionHookExecutor", mock(FmTaskActionHookExecutor.class));
            when(processes.updateStatus(org.mockito.ArgumentMatchers.eq("T"), org.mockito.ArgumentMatchers.eq(pid),
                    org.mockito.ArgumentMatchers.eq("RUNNING"), org.mockito.ArgumentMatchers.eq("COMPLETED"),
                    org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
            when(forms.selectListByParams(anyMap())).thenReturn(row(data));
            ReflectionTestUtils.setField(logic, "formDataService", forms);
            var snapshots = mock(IFmTaskAssignmentSnapshotService.class);
            when(snapshots.selectListByParams(anyMap(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString())).thenReturn(row(new FmTaskAssignmentSnapshot()));
            ReflectionTestUtils.setField(logic, "assignmentSnapshotService", snapshots);
            ReflectionTestUtils.setField(logic, "runtimeService", runtime);
            ReflectionTestUtils.setField(logic, "repositoryService", engine.getRepositoryService());
            var rules = mock(IFmTaskFormRuleService.class);
            var rule = new FmTaskFormRule();
            rule.setTaskDefKey("sign");
            when(rules.findByVersion("T", "review", 1)).thenReturn(List.of(rule));
            ReflectionTestUtils.setField(logic, "taskFormRuleService", rules);
            var versions = mock(IFmFormVersionService.class);
            var version = new FmFormVersion();
            var attachments = mock(FmAttachmentBindingService.class);
            if (resubmit) {
                rule.setFieldPolicy("""
                        {"default":"READ","fields":{"amount":"EDIT"}}
                        """);
                version.setSchemaContent("""
                        {"components":[{"type":"number","key":"amount","label":"Amount","input":true}]}
                        """);
                var mapper = new tools.jackson.databind.ObjectMapper();
                ReflectionTestUtils.setField(logic, "formSubmissionValidator", new FmFormSubmissionValidator(mapper));
                ReflectionTestUtils.setField(logic, "taskFieldPolicyValidator", new FmTaskFieldPolicyValidator(mapper));
                ReflectionTestUtils.setField(logic, "attachmentBindingService", attachments);
            }
            when(versions.selectListByParams(anyMap())).thenReturn(row(version));
            ReflectionTestUtils.setField(logic, "formVersionService", versions);

            try (var db = java.sql.DriverManager.getConnection(url, "sa", "");
                    var statement = db.createStatement()) {
                statement.execute("CREATE TABLE fm_form_data (tenant_id varchar, form_data_id varchar, oid varchar)");
                statement.execute("INSERT INTO fm_form_data VALUES ('T','F','oid')");
                var connection = new ThreadLocal<java.sql.Connection>();
                var firstLocked = new CountDownLatch(1);
                var secondReady = new CountDownLatch(1);
                var first = new ThreadLocal<Boolean>();
                when(forms.lockByFormDataId("T", "F")).thenAnswer(call -> {
                    if (!first.get()) {
                        org.junit.jupiter.api.Assertions.assertTrue(firstLocked.await(10, TimeUnit.SECONDS));
                        secondReady.countDown();
                    }
                    try (var query = connection.get().createStatement();
                            var rows = query.executeQuery(
                                    "SELECT oid FROM fm_form_data WHERE tenant_id='T' AND form_data_id='F' FOR UPDATE")) {
                        org.junit.jupiter.api.Assertions.assertTrue(rows.next());
                        if (first.get()) {
                            firstLocked.countDown();
                            org.junit.jupiter.api.Assertions.assertTrue(secondReady.await(10, TimeUnit.SECONDS));
                        }
                        return rows.getString(1);
                    }
                });
                class Tab implements Callable<String> {
                    final String action, actor, id, key;
                    Tab(String key) {
                        this.key = key;
                        action = resubmit ? "RESUBMIT" : parallel ? "APPROVE" : key;
                        actor = parallel ? key : "alice";
                        id = tasks.createTaskQuery().processInstanceId(pid).taskAssignee(actor).singleResult().getId();
                    }
                    public String call() throws Exception {
                        try (var tx = java.sql.DriverManager.getConnection(url, "sa", "");
                                var users = mockStatic(UserUtils.class)) {
                            tx.setAutoCommit(false);
                            connection.set(tx);
                            first.set(winner.equals(key));
                            var user = mock(User.class);
                            when(user.getUsername()).thenReturn(actor);
                            users.when(UserUtils::getCurrentUser).thenReturn(user);
                            try {
                                logic.action("T", new FmTaskActionRequest(id, action, "review", "revision",
                                        "RETURN".equals(action) ? "correction" : null, 1,
                                        resubmit ? Map.of("amount", first.get() ? 200 : secondAmount) : null, null));
                                tx.commit();
                                return action;
                            } catch (ServiceException error) {
                                tx.rollback();
                                return error.getMessage();
                            } finally {
                                connection.remove();
                                first.remove();
                            }
                        }
                    }
                }
                if (resubmit) {
                    var firstClick = pool.submit(new Tab("first"));
                    var secondClick = pool.submit(new Tab("second"));
                    assertEquals("RESUBMIT", firstClick.get(20, TimeUnit.SECONDS));
                    assertEquals("待辦不存在、已處理或目前帳號無權處理", secondClick.get(20, TimeUnit.SECONDS));
                    assertEquals(2, data.getRevisionNo());
                    assertEquals("SUBMITTED", data.getDataStatus());
                    assertEquals("{\"amount\":200}", data.getDataContent());
                    assertEquals(Map.of("amount", 200), runtime.getVariable(pid, "flowmintFormData"));
                    org.mockito.Mockito.verify(forms).update(data);
                    assertEquals(1L, org.mockito.Mockito.mockingDetails(attachments).getInvocations().stream()
                            .filter(i -> i.getMethod().getName().equals("bindTaskUpdate")).count());
                    assertEquals(List.of("RESUBMIT"), org.mockito.Mockito.mockingDetails(audit).getInvocations()
                            .stream().filter(i -> i.getMethod().getName().equals("recordTaskAction"))
                            .map(i -> i.getArguments()[4]).toList());
                    assertEquals("next", tasks.createTaskQuery().processInstanceId(pid).singleResult().getTaskDefinitionKey());
                    assertEquals(1L, engine.getHistoryService().createHistoricTaskInstanceQuery()
                            .processInstanceId(pid).taskDefinitionKey("next").count());
                    return;
                }
                if (parallel) {
                    var alice = pool.submit(new Tab("alice"));
                    var bob = pool.submit(new Tab("bob"));
                    assertEquals("APPROVE", alice.get(20, TimeUnit.SECONDS));
                    assertEquals("APPROVE", bob.get(20, TimeUnit.SECONDS));
                    var history = engine.getHistoryService();
                    assertEquals(2L, history.createHistoricTaskInstanceQuery().processInstanceId(pid)
                            .taskDefinitionKey("sign").finished().count());
                    assertEquals(ends ? 0L : 1L, tasks.createTaskQuery().processInstanceId(pid).count());
                    assertEquals(ends ? 0L : 1L, history.createHistoricTaskInstanceQuery()
                            .processInstanceId(pid).taskDefinitionKey("next").count());
                    assertEquals(ends ? 1L : 0L, history.createHistoricActivityInstanceQuery()
                            .processInstanceId(pid).activityId("end").finished().count());
                    assertEquals(ends ? 1L : 0L, org.mockito.Mockito.mockingDetails(processes).getInvocations()
                            .stream().filter(i -> i.getMethod().getName().equals("updateStatus")).count());
                    assertEquals(ends ? 1L : 0L, org.mockito.Mockito.mockingDetails(notifications).getInvocations()
                            .stream().filter(i -> i.getMethod().getName().equals("processStatusChanged")).count());
                    assertEquals(List.of("alice", "bob"), org.mockito.Mockito.mockingDetails(audit).getInvocations()
                            .stream().filter(i -> i.getMethod().getName().equals("recordTaskAction"))
                            .map(i -> (String) i.getArguments()[6]).sorted().toList());
                    return;
                }
                var approve = pool.submit(new Tab("APPROVE"));
                var sendBack = pool.submit(new Tab("RETURN"));
                boolean approved = "APPROVE".equals(winner);
                assertEquals(winner, (approved ? approve : sendBack).get(20, TimeUnit.SECONDS));
                assertEquals("待辦不存在、已處理或目前帳號無權處理",
                        (approved ? sendBack : approve).get(20, TimeUnit.SECONDS));
                assertEquals(approved ? "next" : "correction",
                        tasks.createTaskQuery().processInstanceId(pid).singleResult().getTaskDefinitionKey());
                var records = org.mockito.Mockito.mockingDetails(audit).getInvocations().stream()
                        .filter(i -> i.getMethod().getName().equals("recordTaskAction")).toList();
                assertEquals(1, records.size());
                assertEquals(winner, records.getFirst().getArguments()[4]);
            }
        } finally {
            engine.close();
        }
    }
}

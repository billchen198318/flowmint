package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Date;
import java.util.List;
import java.util.Map;

import org.flowable.engine.ProcessEngineConfiguration;
import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.model.User;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.domain.notification.FmNotificationPublisher;
import org.qifu.fm.dto.command.FmTaskAdminReassignRequest;
import org.qifu.fm.dto.command.FmTaskReassignPreviewRequest;
import org.qifu.fm.dto.view.FmActiveTaskOperationsView;
import org.qifu.fm.entity.*;
import org.qifu.fm.logic.IFmRuntimeAuditLogicService;
import org.qifu.fm.service.*;
import org.springframework.test.util.ReflectionTestUtils;

class FmInactiveAssigneeEngineTest {
    private static <T> DefaultResult<List<T>> rows(List<T> values) {
        var result = new DefaultResult<List<T>>();
        result.setValue(values);
        return result;
    }

    private static FmActiveTaskOperationsView view(FmProcessMonitorLogicServiceImpl monitor,
            FmProcessInstance process) {
        List<FmActiveTaskOperationsView> tasks = ReflectionTestUtils.invokeMethod(
                monitor, "activeTasks", "T", process, true);
        assertEquals(1, tasks.size());
        return tasks.getFirst();
    }

    @Test
    void inactiveAssigneeCanBeReplacedWithoutRestartingWorkflow() throws Exception {
        runReassignment(false);
    }

    @Test
    void parallelReplacementPreservesCompletedVoteAndOtherSeat() throws Exception {
        runReassignment(true);
    }

    private void checkParallel(org.flowable.engine.ProcessEngine engine,
            FmIncidentOperationsLogicServiceImpl operations, FmProcessInstance process,
            IFmRuntimeAuditLogicService audit, IFmFormDataService forms) throws Exception {
        var tasks = engine.getTaskService();
        var runtime = engine.getRuntimeService();
        String id = runtime.startProcessInstanceByKey("replace",
                Map.of("voters", List.of("A", "B", "C"))).getId();
        process.setProcessInstanceId(id);
        var taskLogic = mock(FmTaskRuntimeLogicServiceImpl.class, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(taskLogic, "taskService", tasks);
        ReflectionTestUtils.setField(taskLogic, "formDataService", forms);
        var first = tasks.createTaskQuery().processInstanceId(id).taskAssignee("A").singleResult();
        var second = tasks.createTaskQuery().processInstanceId(id).taskAssignee("B").singleResult();
        var third = tasks.createTaskQuery().processInstanceId(id).taskAssignee("C").singleResult();
        String seat = second.getId();
        String execution = second.getExecutionId();
        assertEquals(3, tasks.createTaskQuery().processInstanceId(id).count());
        tasks.complete(first.getId());
        assertEquals(1, runtime.getVariable(execution, "nrOfCompletedInstances"));
        assertEquals(2, runtime.getVariable(execution, "nrOfActiveInstances"));
        assertThrows(ServiceException.class, () -> operations.reassignTask("T",
                new FmTaskAdminReassignRequest(first.getId(), "D", "QA", "closed")));
        assertThrows(ServiceException.class, () -> operations.previewTaskReassign("T",
                new FmTaskReassignPreviewRequest(seat, "C")));
        assertThrows(ServiceException.class, () -> operations.reassignTask("T",
                new FmTaskAdminReassignRequest(seat, "C", "QA", "duplicate")));
        assertEquals("B", taskLogic.lockAndRecheckTask(process, seat, "B").getAssignee());
        var preview = operations.previewTaskReassign("T", new FmTaskReassignPreviewRequest(seat, "D"))
                .getValue();
        assertTrue(preview.multiInstance());
        assertEquals("B", preview.previousAssignee());
        assertEquals("D", preview.targetAccount());
        var request = new FmTaskAdminReassignRequest(seat, "D", "QA coverage", "replaceB");
        operations.reassignTask("T", request);
        operations.reassignTask("T", request);
        verify(audit).recordTaskAction(eq("T"), eq(id), eq(seat), eq("review"),
                eq("ADMIN_REASSIGN"), eq("REASSIGNED_FROM:B;REASSIGNED_TO:D"),
                eq("operator"), eq("applicant"), isNull(), eq("QA coverage"), any(), any(), any());
        verify(audit).recordAssignmentSnapshot(argThat(cmd -> seat.equals(cmd.taskId())
                && cmd.resolutionContext().contains("PREVIOUS=B")
                && "D".equals(cmd.candidates().getFirst().account())), any());
        assertThrows(ServiceException.class, () -> taskLogic.lockAndRecheckTask(process, seat, "B"));
        var replacement = taskLogic.lockAndRecheckTask(process, seat, "D");
        assertEquals(execution, replacement.getExecutionId());
        assertEquals("D", replacement.getAssignee());
        assertEquals(3, runtime.getVariable(execution, "nrOfInstances"));
        assertEquals(1, runtime.getVariable(execution, "nrOfCompletedInstances"));
        assertEquals(2, runtime.getVariable(execution, "nrOfActiveInstances"));
        assertEquals(2, tasks.createTaskQuery().processInstanceId(id).count());
        tasks.complete(replacement.getId());
        assertEquals(2, runtime.getVariable(third.getExecutionId(), "nrOfCompletedInstances"));
        assertEquals(1, runtime.getVariable(third.getExecutionId(), "nrOfActiveInstances"));
        var remaining = tasks.createTaskQuery().processInstanceId(id).singleResult();
        assertEquals(third.getId(), remaining.getId());
        assertEquals("C", remaining.getAssignee());
        tasks.complete(remaining.getId());
        assertEquals(0, runtime.createProcessInstanceQuery().processInstanceId(id).count());
        var finished = engine.getHistoryService().createHistoricTaskInstanceQuery()
                .processInstanceId(id).finished().list();
        assertEquals(3, finished.size());
        assertEquals(List.of("A", "C", "D"), finished.stream().map(t -> t.getAssignee()).sorted().toList());
    }

    private void runReassignment(boolean parallel) throws Exception {
        var engine = ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:mem:reassignment-" + parallel + ";DB_CLOSE_DELAY=-1")
                .setDatabaseSchemaUpdate("true").setAsyncExecutorActivate(false).buildProcessEngine();
        try {
            engine.getRepositoryService().createDeployment().addString("replace.bpmn20.xml", """
                    <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                        xmlns:flowable="http://flowable.org/bpmn" targetNamespace="QA">
                      <process id="replace" isExecutable="true">
                        <startEvent id="start"/>
                        <sequenceFlow id="a" sourceRef="start" targetRef="review"/>
                        %s
                        <sequenceFlow id="b" sourceRef="review" targetRef="end"/>
                        <endEvent id="end"/>
                      </process>
                    </definitions>
                    """.formatted(parallel ? """
                        <userTask id="review" name="Review" flowable:assignee="${voter}">
                          <multiInstanceLoopCharacteristics isSequential="false"
                              flowable:collection="voters" flowable:elementVariable="voter">
                            <completionCondition>${nrOfCompletedInstances == nrOfInstances}</completionCondition>
                          </multiInstanceLoopCharacteristics>
                        </userTask>
                        """ : "<userTask id=\"review\" name=\"Review\" flowable:assignee=\"original\"/>")).deploy();
            var tasks = engine.getTaskService();
            var runtime = engine.getRuntimeService();
            var employees = mock(IFmEmployeeService.class);
            var accounts = mock(IFmTenantAccountService.class);
            var policies = mock(IFmTaskPolicyService.class);
            var processes = mock(IFmProcessInstanceService.class);
            var forms = mock(IFmFormDataService.class);
            var snapshots = mock(IFmTaskAssignmentSnapshotService.class);
            var audit = mock(IFmRuntimeAuditLogicService.class);
            var notifications = mock(FmNotificationPublisher.class);
            var monitor = new FmProcessMonitorLogicServiceImpl(tasks, processes, null, forms,
                    null, null, policies, employees, accounts, null, null);
            var operations = new FmIncidentOperationsLogicServiceImpl(tasks, runtime, null,
                    employees, accounts, processes, forms, snapshots, audit, null, policies,
                    null, null, null, notifications, null);
            var policy = new FmTaskPolicy();
            policy.setAssignmentMode(parallel ? "ALL" : "ASSIGNEE");
            policy.setTaskDefKey("review");
            when(policies.findByVersion("T", "P", 1)).thenReturn(List.of(policy));
            var process = new FmProcessInstance();
            process.setTenantId("T");
            process.setProcessDefId("P");
            process.setProcessVersionNo(1);
            process.setInstanceStatus("RUNNING");
            process.setFormDataId("F");
            var form = new FmFormData();
            form.setFormDataId("F");
            form.setOwnerAccount("applicant");
            var snapshot = new FmTaskAssignmentSnapshot();
            when(processes.selectListByParams(anyMap())).thenReturn(rows(List.of(process)));
            when(forms.selectListByParams(anyMap())).thenReturn(rows(List.of(form)));
            when(snapshots.selectListByParams(anyMap())).thenReturn(rows(List.of(snapshot)));
            when(audit.recordAssignmentSnapshot(any(), any())).thenReturn("snapshot");
            var expired = new java.util.HashSet<String>();
            var disabled = new java.util.HashSet<String>();
            when(employees.selectListByParams(anyMap())).thenAnswer(call -> {
                Map<String, Object> params = call.getArgument(0);
                assertEquals("T", params.get("tenantId"));
                assertEquals("ACTIVE", params.get("status"));
                var employee = new FmEmployee();
                employee.setAccount((String) params.get("account"));
                if (expired.contains(employee.getAccount())) employee.setEffectiveTo(new Date(0));
                return rows(List.of(employee));
            });
            when(accounts.selectListByParams(anyMap())).thenAnswer(call -> {
                Map<String, Object> params = call.getArgument(0);
                assertEquals("T", params.get("tenantId"));
                assertEquals("ACTIVE", params.get("status"));
                return rows(disabled.contains(params.get("account"))
                        ? List.of() : List.of(new FmTenantAccount()));
            });
            var user = mock(User.class);
            when(user.getUserId()).thenReturn("operator");
            try (var users = mockStatic(UserUtils.class)) {
                users.when(UserUtils::isAdmin).thenReturn(true);
                users.when(UserUtils::getCurrentUser).thenReturn(user);
                if (parallel) {
                    checkParallel(engine, operations, process, audit, forms);
                    return;
                }
                for (String reason : List.of("離職", "租戶停用")) {
                    expired.clear();
                    disabled.clear();
                    String id = runtime.startProcessInstanceByKey("replace").getId();
                    process.setProcessInstanceId(id);
                    var initial = view(monitor, process);
                    assertEquals("", initial.assigneeWarning());
                    String taskId = initial.taskId();
                    boolean left = reason.equals("離職");
                    (left ? expired : disabled).add("original");
                    var blocked = view(monitor, process);
                    assertTrue(blocked.assigneeWarning().contains(left ? "員工" : "租戶"));
                    assertTrue(blocked.reassignable());
                    assertEquals("original", blocked.assignee());
                    (left ? expired : disabled).add("invalid");
                    assertThrows(ServiceException.class, () -> operations.reassignTask("T",
                            new FmTaskAdminReassignRequest(taskId, "invalid", reason, "bad")));
                    assertThrows(ServiceException.class, () -> operations.reassignTask("T",
                            new FmTaskAdminReassignRequest(taskId, "new", " ", "blank")));
                    var preview = operations.previewTaskReassign("T",
                            new FmTaskReassignPreviewRequest(taskId, "new")).getValue();
                    assertEquals("original", preview.previousAssignee());
                    assertEquals("new", preview.targetAccount());
                    var request = new FmTaskAdminReassignRequest(taskId, "new", reason, "key-" + id);
                    operations.reassignTask("T", request);
                    operations.reassignTask("T", request);
                    verify(audit).recordTaskAction(eq("T"), eq(id), eq(taskId), eq("review"),
                            eq("ADMIN_REASSIGN"), eq("REASSIGNED_FROM:original;REASSIGNED_TO:new"),
                            eq("operator"), eq("applicant"), isNull(), eq(reason), same(form),
                            same(snapshot), any());
                    verify(audit).recordAssignmentSnapshot(argThat(cmd -> taskId.equals(cmd.taskId())
                            && cmd.resolutionContext().contains("PREVIOUS=original")
                            && "new".equals(cmd.candidates().getFirst().account())), any());
                    var updated = view(monitor, process);
                    assertEquals("", updated.assigneeWarning());
                    assertEquals(taskId, updated.taskId());
                    assertEquals("new", updated.assignee());
                    assertEquals(0, tasks.createTaskQuery().taskAssignee("original").count());
                    tasks.complete(taskId);
                    assertEquals(0, runtime.createProcessInstanceQuery().processInstanceId(id).count());
                }
            }
        } finally {
            engine.close();
        }
    }
}

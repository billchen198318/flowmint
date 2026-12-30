package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.List;

import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.model.User;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.domain.tenant.FmTenantStatusGuard;
import org.qifu.fm.dto.command.FmTaskAddSignRequest;
import org.qifu.fm.dto.command.FmTaskResolveRequest;
import org.qifu.fm.dto.command.FmTaskTransferRequest;
import org.qifu.fm.entity.FmEmployee;
import org.qifu.fm.entity.FmFormData;
import org.qifu.fm.entity.FmProcessInstance;
import org.qifu.fm.entity.FmTaskAssignmentSnapshot;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.entity.FmTenantAccount;
import org.qifu.fm.logic.IFmRuntimeAuditLogicService;
import org.qifu.fm.service.IFmEmployeeService;
import org.qifu.fm.service.IFmFormDataService;
import org.qifu.fm.service.IFmProcessInstanceService;
import org.qifu.fm.service.IFmTaskAssignmentSnapshotService;
import org.qifu.fm.service.IFmTaskPolicyService;
import org.qifu.fm.service.IFmTenantAccountService;
import org.flowable.engine.ProcessEngineConfiguration;
import org.flowable.task.api.DelegationState;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class FmSequentialAddSignEngineTest {

    @Test
    void completionReturnsToTheInitiatorOfEachRoundAfterTransfer() {
        var engine = ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:mem:fm-sequential-add-sign;DB_CLOSE_DELAY=-1")
                .setDatabaseSchemaUpdate("true")
                .setAsyncExecutorActivate(false)
                .buildProcessEngine();
        try {
            var tasks = engine.getTaskService();
            var logic = mock(FmTaskRuntimeLogicServiceImpl.class, CALLS_REAL_METHODS);
            ReflectionTestUtils.setField(logic, "taskService", tasks);
            var task = tasks.newTask();
            tasks.saveTask(task);
            String id = task.getId();
            tasks.addCandidateUser(id, "alice");
            logic.startSequentialAddSign(task, "alice", "bob");
            assertEquals("bob", tasks.createTaskQuery().taskId(id).singleResult().getAssignee());
            tasks.resolveTask(id);
            assertEquals("alice", tasks.createTaskQuery().taskId(id).singleResult().getAssignee());

            tasks.deleteCandidateUser(id, "alice");
            tasks.setAssignee(id, "carol");
            var transferred = tasks.createTaskQuery().taskId(id).singleResult();
            assertEquals("alice", transferred.getOwner());
            logic.startSequentialAddSign(transferred, "carol", "david");
            var pending = tasks.createTaskQuery().taskId(id).singleResult();
            assertEquals("carol", pending.getOwner());
            assertEquals("david", pending.getAssignee());
            assertEquals(DelegationState.PENDING, pending.getDelegationState());
            tasks.resolveTask(id);
            assertEquals("carol", tasks.createTaskQuery().taskId(id).singleResult().getAssignee());
            assertEquals(0L, tasks.createTaskQuery().taskId(id).taskCandidateOrAssigned("alice").count());
        } finally {
            engine.close();
        }
    }

    private static <T> DefaultResult<List<T>> row(T value) {
        var result = new DefaultResult<List<T>>();
        result.setValue(List.of(value));
        return result;
    }

    @Test
    void transferDuringPendingAddSignReturnsToCurrentRoundOwner() throws Exception {
        var engine = ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:mem:fm-pending-transfer;DB_CLOSE_DELAY=-1")
                .setDatabaseSchemaUpdate("true")
                .setAsyncExecutorActivate(false)
                .buildProcessEngine();
        try (var users = mockStatic(UserUtils.class)) {
            engine.getRepositoryService().createDeployment().addString("review.bpmn20.xml", """
                    <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                        xmlns:flowable="http://flowable.org/bpmn" targetNamespace="fm">
                      <process id="review" isExecutable="true">
                        <startEvent id="start"/>
                        <sequenceFlow id="a" sourceRef="start" targetRef="sign"/>
                        <userTask id="sign" flowable:assignee="alice"/>
                        <sequenceFlow id="b" sourceRef="sign" targetRef="end"/>
                        <endEvent id="end"/>
                      </process>
                    </definitions>
                    """).deploy();
            var runtime = engine.getRuntimeService();
            var pid = runtime.startProcessInstanceByKey("review").getId();
            var tasks = engine.getTaskService();
            var id = tasks.createTaskQuery().processInstanceId(pid).singleResult().getId();
            var logic = mock(FmTaskRuntimeLogicServiceImpl.class, CALLS_REAL_METHODS);
            ReflectionTestUtils.setField(logic, "taskService", tasks);
            ReflectionTestUtils.setField(logic, "tenantStatusGuard", mock(FmTenantStatusGuard.class));
            ReflectionTestUtils.setField(logic, "auditLogicService", mock(IFmRuntimeAuditLogicService.class));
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
            policy.setAllowTransfer("Y");
            policy.setAllowAddSign("Y");
            when(policies.findByVersion("T", "review", 1)).thenReturn(List.of(policy));
            ReflectionTestUtils.setField(logic, "taskPolicyService", policies);
            var forms = mock(IFmFormDataService.class);
            when(forms.selectListByParams(anyMap())).thenReturn(row(new FmFormData()));
            ReflectionTestUtils.setField(logic, "formDataService", forms);
            var snapshots = mock(IFmTaskAssignmentSnapshotService.class);
            when(snapshots.selectListByParams(anyMap())).thenReturn(row(new FmTaskAssignmentSnapshot()));
            ReflectionTestUtils.setField(logic, "assignmentSnapshotService", snapshots);
            var user = mock(User.class);
            users.when(UserUtils::getCurrentUser).thenReturn(user);
            var done = new FmTaskResolveRequest(id, "done");
            when(user.getUsername()).thenReturn("alice");
            logic.addSign("T", new FmTaskAddSignRequest(id, "bob", null, "review"));
            when(user.getUsername()).thenReturn("bob");
            logic.transfer("T", new FmTaskTransferRequest(id, "carol", null, "cover"));
            var pending = tasks.createTaskQuery().taskId(id).singleResult();
            assertEquals("alice", pending.getOwner());
            assertEquals("carol", pending.getAssignee());
            assertEquals(DelegationState.PENDING, pending.getDelegationState());
            assertThrows(ServiceException.class, () -> logic.completeAddSign("T", done));
            when(user.getUsername()).thenReturn("carol");
            logic.completeAddSign("T", done);
            assertEquals("alice", tasks.createTaskQuery().taskId(id).singleResult().getAssignee());
            when(user.getUsername()).thenReturn("alice");
            logic.transfer("T", new FmTaskTransferRequest(id, "david", null, "handover"));
            when(user.getUsername()).thenReturn("david");
            logic.addSign("T", new FmTaskAddSignRequest(id, "eve", null, "second review"));
            when(user.getUsername()).thenReturn("eve");
            logic.completeAddSign("T", done);
            var returned = tasks.createTaskQuery().taskId(id).singleResult();
            assertEquals("david", returned.getAssignee());
            assertEquals(DelegationState.RESOLVED, returned.getDelegationState());
            when(user.getUsername()).thenReturn("david");
            assertThrows(ServiceException.class, () -> logic.completeAddSign("T", done));
            tasks.complete(id);
            assertEquals(0L, runtime.createProcessInstanceQuery().processInstanceId(pid).count());
        } finally {
            engine.close();
        }
    }
}

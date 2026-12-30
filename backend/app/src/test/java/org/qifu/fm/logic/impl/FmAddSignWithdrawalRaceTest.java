package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.flowable.engine.ProcessEngineConfiguration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.model.User;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.domain.incident.FmAssignmentIncidentRecorder;
import org.qifu.fm.domain.notification.FmNotificationPublisher;
import org.qifu.fm.domain.runtime.FmParallelAddSignRequestValidator;
import org.qifu.fm.domain.tenant.FmTenantStatusGuard;
import org.qifu.fm.dto.command.FmParallelAddSignCompleteRequest;
import org.qifu.fm.entity.*;
import org.qifu.fm.logic.IFmGroovyCancellationLogicService;
import org.qifu.fm.logic.IFmRuntimeAuditLogicService;
import org.qifu.fm.service.*;
import org.springframework.test.util.ReflectionTestUtils;

class FmAddSignWithdrawalRaceTest {
    private static <T> DefaultResult<List<T>> row(T value) {
        var result = new DefaultResult<List<T>>();
        result.setValue(List.of(value));
        return result;
    }

    private static FmTaskParallelAddSign batch(String pid, String parent, String status) {
        var value = new FmTaskParallelAddSign();
        value.setOid("B");
        value.setTenantId("T");
        value.setProcessInstanceId(pid);
        value.setParentTaskId(parent);
        value.setInitiatorAccount("manager");
        value.setStatus(status);
        value.setLockVersion(1);
        value.setCompletedCount(1);
        value.setTotalCount(2);
        return value;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void lastReplyAndWithdrawal(boolean replyFirst) throws Exception {
        var engine = ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:mem:withdraw-" + replyFirst + ";DB_CLOSE_DELAY=-1")
                .setDatabaseSchemaUpdate("true").setAsyncExecutorActivate(false).buildProcessEngine();
        try (var pool = Executors.newFixedThreadPool(2)) {
            engine.getRepositoryService().createDeployment().addString("sign.bpmn20.xml", """
                    <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="fm">
                      <process id="sign" isExecutable="true">
                        <startEvent id="start"/>
                        <sequenceFlow id="a" sourceRef="start" targetRef="review"/>
                        <userTask id="review"/>
                        <sequenceFlow id="b" sourceRef="review" targetRef="end"/>
                        <endEvent id="end"/>
                      </process>
                    </definitions>
                    """).deploy();
            var runtime = engine.getRuntimeService();
            var tasks = engine.getTaskService();
            String pid = runtime.startProcessInstanceByKey("sign").getId();
            String parent = tasks.createTaskQuery().processInstanceId(pid).singleResult().getId();
            tasks.setVariableLocal(parent, FmParallelAddSignStartService.WAITING_VARIABLE, true);
            var child = tasks.newTask();
            child.setParentTaskId(parent);
            child.setAssignee("voter");
            tasks.saveTask(child);
            String id = child.getId();

            var batches = mock(IFmTaskParallelAddSignService.class);
            var members = mock(IFmTaskParallelAddSignMemberService.class);
            var state = new AtomicReference<>("WAITING");
            var member = new FmTaskParallelAddSignMember();
            member.setOid("M");
            member.setParallelAddSignOid("B");
            member.setFlowableTaskId(id);
            member.setMemberAccount("voter");
            member.setStatus("PENDING");
            member.setLockVersion(0);
            // Pause the losing request after its initial read, before it acquires the batch lock.
            var observed = new CountDownLatch(1);
            var finished = new CountDownLatch(1);
            when(batches.findByProcessInstance("T", pid)).thenAnswer(call -> {
                var snapshot = batch(pid, parent, state.get());
                if (replyFirst) {
                    observed.countDown();
                    assertTrue(finished.await(10, TimeUnit.SECONDS));
                }
                return List.of(snapshot);
            });
            when(members.findPendingByTask("T", id)).thenAnswer(call -> {
                if (!replyFirst) {
                    observed.countDown();
                    assertTrue(finished.await(10, TimeUnit.SECONDS));
                }
                return member;
            });
            when(batches.lockByOid("T", "B")).thenAnswer(call -> batch(pid, parent, state.get()));
            when(members.findByBatch("T", "B")).thenReturn(List.of(member));
            when(members.completePending("T", "M", 0, "AGREED", "ok")).thenAnswer(call -> {
                member.setStatus("AGREED");
                return 1;
            });
            when(batches.incrementResult("T", "B", 1, true)).thenReturn(1);
            when(batches.completeWaiting("T", "B", 2)).thenAnswer(call ->
                    state.compareAndSet("WAITING", "COMPLETED") ? 1 : 0);
            when(members.cancelPendingByBatch("T", "B")).thenAnswer(call -> {
                if (!"PENDING".equals(member.getStatus())) return 0;
                member.setStatus("CANCELLED");
                return 1;
            });
            when(batches.cancelWaiting("T", "B", 1)).thenAnswer(call ->
                    state.compareAndSet("WAITING", "CANCELLED") ? 1 : 0);

            var processes = mock(IFmProcessInstanceService.class);
            var process = new FmProcessInstance();
            process.setProcessInstanceId(pid);
            process.setFormDataId("F");
            process.setInitiatorAccount("owner");
            process.setInstanceStatus("RUNNING");
            when(processes.selectListByParams(anyMap())).thenReturn(row(process));
            when(processes.updateStatus(eq("T"), eq(pid), eq("RUNNING"), eq("CANCELLED"), any(), eq("owner")))
                    .thenReturn(true);
            var forms = mock(IFmFormDataService.class);
            var form = new FmFormData();
            form.setFormDataId("F");
            form.setOwnerAccount("owner");
            when(forms.selectListByParams(anyMap())).thenReturn(row(form));
            var accounts = mock(IFmTenantAccountService.class);
            when(accounts.selectListByParams(anyMap())).thenReturn(row(new FmTenantAccount()));
            var audit = mock(IFmRuntimeAuditLogicService.class);
            var notifications = mock(FmNotificationPublisher.class);
            var reply = new FmParallelAddSignCompleteService(tasks, batches, members, processes, forms,
                    audit, new FmParallelAddSignRequestValidator(), notifications);
            var tracking = mock(FmRequestTrackingLogicServiceImpl.class, CALLS_REAL_METHODS);
            ReflectionTestUtils.setField(tracking, "parallelAddSignLifecycleService",
                    new FmParallelAddSignLifecycleService(tasks, batches, members));
            ReflectionTestUtils.setField(tracking, "runtimeService", runtime);
            ReflectionTestUtils.setField(tracking, "tenantStatusGuard", mock(FmTenantStatusGuard.class));
            ReflectionTestUtils.setField(tracking, "tenantAccountService", accounts);
            ReflectionTestUtils.setField(tracking, "processInstanceService", processes);
            ReflectionTestUtils.setField(tracking, "formDataService", forms);
            ReflectionTestUtils.setField(tracking, "auditLogicService", audit);
            ReflectionTestUtils.setField(tracking, "notificationPublisher", notifications);
            ReflectionTestUtils.setField(tracking, "incidentRecorder", mock(FmAssignmentIncidentRecorder.class));
            ReflectionTestUtils.setField(tracking, "groovyCancellation", mock(IFmGroovyCancellationLogicService.class));

            var voter = pool.submit(() -> {
                try (var users = mockStatic(UserUtils.class)) {
                    var user = mock(User.class);
                    when(user.getUsername()).thenReturn("voter");
                    users.when(UserUtils::getCurrentUser).thenReturn(user);
                    if (replyFirst) assertTrue(observed.await(10, TimeUnit.SECONDS));
                    var request = new FmParallelAddSignCompleteRequest(id, "AGREE", "ok");
                    if (replyFirst) {
                        reply.complete("T", request);
                        assertEquals(false, tasks.getVariableLocal(parent, FmParallelAddSignStartService.WAITING_VARIABLE));
                    } else {
                        assertThrows(ServiceException.class, () -> reply.complete("T", request));
                    }
                } finally {
                    if (replyFirst) finished.countDown();
                }
                return null;
            });
            var owner = pool.submit(() -> {
                try (var users = mockStatic(UserUtils.class)) {
                    var user = mock(User.class);
                    when(user.getUsername()).thenReturn("owner");
                    users.when(UserUtils::getCurrentUser).thenReturn(user);
                    if (!replyFirst) assertTrue(observed.await(10, TimeUnit.SECONDS));
                    tracking.withdraw("T", pid, "revise");
                } finally {
                    if (!replyFirst) finished.countDown();
                }
                return null;
            });
            voter.get(20, TimeUnit.SECONDS);
            owner.get(20, TimeUnit.SECONDS);
            assertEquals("CANCELLED", form.getDataStatus());
            assertEquals(0L, runtime.createProcessInstanceQuery().processInstanceId(pid).count());
            assertEquals(0L, tasks.createTaskQuery().count());
            assertEquals(replyFirst ? "COMPLETED" : "CANCELLED", state.get());
            assertEquals(replyFirst ? "AGREED" : "CANCELLED", member.getStatus());
            var events = mockingDetails(notifications).getInvocations().stream()
                    .map(i -> i.getArguments()[i.getMethod().getName().equals("parallelAddSignEvent") ? 3 : 2])
                    .toList();
            assertEquals(replyFirst ? List.of("PARALLEL_ADD_SIGN_REPLIED", "PARALLEL_ADD_SIGN_COMPLETED",
                    "CANCELLED") : List.of("CANCELLED"), events);
        } finally {
            engine.close();
        }
    }
}

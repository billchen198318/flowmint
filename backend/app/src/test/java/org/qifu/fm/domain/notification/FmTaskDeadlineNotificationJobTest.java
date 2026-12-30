package org.qifu.fm.domain.notification;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Date;
import java.util.List;
import java.util.ArrayList;

import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskQuery;
import org.junit.jupiter.api.Test;
import org.qifu.fm.entity.FmTaskParallelAddSign;
import org.qifu.fm.entity.FmTaskParallelAddSignMember;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.flowable.FmTaskAssignmentListener;
import org.qifu.fm.service.IFmTaskParallelAddSignMemberService;
import org.qifu.fm.service.IFmTaskParallelAddSignService;
import org.qifu.fm.service.IFmTaskPolicyService;

class FmTaskDeadlineNotificationJobTest {

    @Test
    void scansLaterDueDatesWithoutOffsetWhenEarlierTasksDisappear() {
        TaskService taskService = mock(TaskService.class);
        TaskQuery first = mock(TaskQuery.class);
        TaskQuery boundaryQuery = mock(TaskQuery.class);
        TaskQuery later = mock(TaskQuery.class);
        Date firstDue = new Date(System.currentTimeMillis() - 3000);
        Date boundary = new Date(System.currentTimeMillis() - 2000);
        Task earlier = mock(Task.class);
        Task atBoundary = mock(Task.class);
        Task laterTask = mock(Task.class);
        when(earlier.getDueDate()).thenReturn(firstDue);
        when(atBoundary.getDueDate()).thenReturn(boundary);
        when(laterTask.getDueDate()).thenReturn(new Date(System.currentTimeMillis() - 1000));
        List<Task> page = new ArrayList<>(java.util.Collections.nCopies(499, earlier));
        page.add(atBoundary);
        when(taskService.createTaskQuery()).thenReturn(first, boundaryQuery, later);
        when(first.taskDueBefore(any())).thenReturn(first);
        when(first.orderByTaskDueDate()).thenReturn(first);
        when(first.asc()).thenReturn(first);
        when(first.listPage(0, 500)).thenReturn(page);
        when(boundaryQuery.taskDueDate(boundary)).thenReturn(boundaryQuery);
        when(boundaryQuery.orderByTaskId()).thenReturn(boundaryQuery);
        when(boundaryQuery.asc()).thenReturn(boundaryQuery);
        when(boundaryQuery.list()).thenReturn(List.of(atBoundary));
        when(later.taskDueBefore(any())).thenReturn(later);
        when(later.taskDueAfter(boundary)).thenReturn(later);
        when(later.orderByTaskDueDate()).thenReturn(later);
        when(later.asc()).thenReturn(later);
        when(later.listPage(0, 500)).thenReturn(List.of(laterTask));
        var job = new FmTaskDeadlineNotificationJob(taskService,
                mock(IFmTaskPolicyService.class), mock(FmNotificationPublisher.class),
                mock(IFmTaskParallelAddSignService.class),
                mock(IFmTaskParallelAddSignMemberService.class));

        job.notifyDeadlines();

        verify(later).taskDueAfter(boundary);
        verify(later).listPage(0, 500);
    }

    @Test
    void resolvesStandaloneParallelTaskPolicyFromParentAndBatch() throws Exception {
        TaskService taskService = mock(TaskService.class);
        TaskQuery query = mock(TaskQuery.class);
        Task task = mock(Task.class);
        IFmTaskPolicyService policyService = mock(IFmTaskPolicyService.class);
        IFmTaskParallelAddSignService batchService =
                mock(IFmTaskParallelAddSignService.class);
        IFmTaskParallelAddSignMemberService memberService =
                mock(IFmTaskParallelAddSignMemberService.class);
        FmNotificationPublisher publisher = mock(FmNotificationPublisher.class);
        FmTaskDeadlineNotificationJob job = new FmTaskDeadlineNotificationJob(
                taskService, policyService, publisher, batchService, memberService);

        when(taskService.createTaskQuery()).thenReturn(query);
        when(query.taskDueBefore(any())).thenReturn(query);
        when(query.orderByTaskDueDate()).thenReturn(query);
        when(query.asc()).thenReturn(query);
        when(query.listPage(0, 500)).thenReturn(List.of(task));
        when(task.getId()).thenReturn("parallel-task");
        when(task.getParentTaskId()).thenReturn("parent-task");
        when(task.getAssignee()).thenReturn("member");
        when(task.getName()).thenReturn("平行加簽");
        when(task.getDueDate()).thenReturn(new Date(System.currentTimeMillis() - 1000));
        when(query.taskId("parallel-task")).thenReturn(query);
        when(query.active()).thenReturn(query);
        when(query.includeIdentityLinks()).thenReturn(query);
        when(query.singleResult()).thenReturn(task);
        when(taskService.getVariable("parent-task",
                FmTaskAssignmentListener.VARIABLE_TENANT_ID)).thenReturn("tenant");
        when(taskService.getVariable("parent-task",
                FmTaskAssignmentListener.VARIABLE_PROCESS_DEF_ID)).thenReturn("process-def");
        when(taskService.getVariable("parent-task",
                FmTaskAssignmentListener.VARIABLE_PROCESS_VERSION_NO)).thenReturn(1);
        FmTaskParallelAddSignMember member = new FmTaskParallelAddSignMember();
        member.setParallelAddSignOid("batch");
        when(memberService.findPendingByTask("tenant", "parallel-task"))
                .thenReturn(member);
        FmTaskParallelAddSign batch = new FmTaskParallelAddSign();
        batch.setStatus("WAITING");
        batch.setTaskDefinitionKey("approval");
        when(batchService.selectByPrimaryKey("batch"))
                .thenReturn(result(batch));
        FmTaskPolicy policy = new FmTaskPolicy();
        policy.setTenantId("tenant");
        policy.setTaskDefKey("approval");
        when(policyService.findByVersion("tenant", "process-def", 1))
                .thenReturn(List.of(policy));

        job.notifyDeadlines();

        verify(publisher).taskDeadline(
                eq("tenant"), eq("parallel-task"), eq("平行加簽"),
                eq("TASK_OVERDUE"), eq(List.of("member")), any(Date.class));
    }

    private org.qifu.base.model.DefaultResult<FmTaskParallelAddSign> result(
            FmTaskParallelAddSign value) {
        org.qifu.base.model.DefaultResult<FmTaskParallelAddSign> result =
                new org.qifu.base.model.DefaultResult<>();
        result.setValue(value);
        return result;
    }
}

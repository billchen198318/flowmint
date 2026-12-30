package org.qifu.fm.domain.notification;

import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskQuery;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.flowable.FmTaskAssignmentListener;
import org.qifu.fm.service.IFmTaskPolicyService;
import org.qifu.fm.service.IFmTaskParallelAddSignMemberService;
import org.qifu.fm.service.IFmTaskParallelAddSignService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class FmTaskDeadlineNotificationJob {

    private static final Logger LOGGER = LoggerFactory.getLogger(
            FmTaskDeadlineNotificationJob.class);
    private static final int PAGE_SIZE = 500;

    private final TaskService taskService;
    private final IFmTaskPolicyService taskPolicyService;
    private final FmNotificationPublisher notificationPublisher;
    private final IFmTaskParallelAddSignService parallelBatchService;
    private final IFmTaskParallelAddSignMemberService parallelMemberService;

    public FmTaskDeadlineNotificationJob(TaskService taskService,
            IFmTaskPolicyService taskPolicyService,
            FmNotificationPublisher notificationPublisher,
            IFmTaskParallelAddSignService parallelBatchService,
            IFmTaskParallelAddSignMemberService parallelMemberService) {
        this.taskService = taskService;
        this.taskPolicyService = taskPolicyService;
        this.notificationPublisher = notificationPublisher;
        this.parallelBatchService = parallelBatchService;
        this.parallelMemberService = parallelMemberService;
    }

    @Scheduled(initialDelay = 90000, fixedDelay = 300000)
    public void notifyDeadlines() {
        Date now = new Date();
        Date horizon = Date.from(now.toInstant().plus(8760, ChronoUnit.HOURS));
        Date cursor = null;
        while (true) {
            TaskQuery query = taskService.createTaskQuery().taskDueBefore(horizon);
            if (cursor != null) {
                query.taskDueAfter(cursor);
            }
            List<Task> tasks = query.orderByTaskDueDate().asc().listPage(0, PAGE_SIZE);
            if (tasks.isEmpty()) {
                return;
            }
            if (tasks.size() < PAGE_SIZE) {
                tasks.forEach(task -> notifyTask(task, now));
                return;
            }
            Date boundary = tasks.get(tasks.size() - 1).getDueDate();
            tasks.stream().filter(task -> task.getDueDate().before(boundary))
                    .forEach(task -> notifyTask(task, now));
            taskService.createTaskQuery().taskDueDate(boundary)
                    .orderByTaskId().asc().list()
                    .forEach(task -> notifyTask(task, now));
            cursor = boundary;
        }
    }

    private void notifyTask(Task task, Date scanTime) {
        try {
            FmTaskPolicy policy = policy(task);
            if (policy == null || deadlineEvent(task, policy, scanTime) == null) {
                return;
            }
            // A page can outlive an assignment, a due date change or the task itself.
            Task current = taskService.createTaskQuery().taskId(task.getId())
                    .active().includeIdentityLinks().singleResult();
            if (current == null) {
                return;
            }
            Date now = new Date();
            String eventType = deadlineEvent(current, policy, now);
            if (eventType != null) {
                notificationPublisher.taskDeadline(policy.getTenantId(), current.getId(),
                        current.getName(), eventType, recipients(current), now);
            }
        } catch (Exception exception) {
            LOGGER.warn("FlowMint task deadline notification failed for task {}: {}",
                    task.getId(), exception.getMessage());
        }
    }

    private String deadlineEvent(Task task, FmTaskPolicy policy, Date now) {
        Date due = task.getDueDate();
        if (due == null) return null;
        if (!due.after(now)) return "TASK_OVERDUE";
        Integer hours = policy.getReminderBeforeHours();
        return hours != null && !due.toInstant().minus(hours, ChronoUnit.HOURS).isAfter(now.toInstant())
                ? "TASK_DUE_SOON" : null;
    }

    private FmTaskPolicy policy(Task task) {
        String tenantId = variable(task, FmTaskAssignmentListener.VARIABLE_TENANT_ID);
        String processDefId = variable(task,
                FmTaskAssignmentListener.VARIABLE_PROCESS_DEF_ID);
        String version = variable(task,
                FmTaskAssignmentListener.VARIABLE_PROCESS_VERSION_NO);
        if (StringUtils.isAnyBlank(tenantId, processDefId, version)) {
            return null;
        }
        String taskDefinitionKey = task.getTaskDefinitionKey();
        if (StringUtils.isBlank(taskDefinitionKey)
                && StringUtils.isNotBlank(task.getParentTaskId())) {
            var member = parallelMemberService.findPendingByTask(tenantId, task.getId());
            if (member != null) {
                var batch = parallelBatchService
                        .selectByPrimaryKey(member.getParallelAddSignOid()).getValue();
                if (batch != null && "WAITING".equals(batch.getStatus())) {
                    taskDefinitionKey = batch.getTaskDefinitionKey();
                }
            }
        }
        final String policyTaskKey = taskDefinitionKey;
        return taskPolicyService.findByVersion(tenantId, processDefId,
                Integer.valueOf(version)).stream()
                .filter(value -> policyTaskKey != null
                        && policyTaskKey.equals(value.getTaskDefKey()))
                .findFirst().orElse(null);
    }

    private String variable(Task task, String name) {
        Object value = taskService.getVariable(task.getId(), name);
        if (value == null && StringUtils.isNotBlank(task.getParentTaskId())) {
            value = taskService.getVariable(task.getParentTaskId(), name);
        }
        return value == null ? null : value.toString();
    }

    private List<String> recipients(Task task) {
        if (StringUtils.isNotBlank(task.getAssignee())) {
            return List.of(task.getAssignee());
        }
        Set<String> accounts = new LinkedHashSet<>();
        for (var link : task.getIdentityLinks()) {
            if ("candidate".equals(link.getType()) && StringUtils.isNotBlank(link.getUserId())) {
                accounts.add(link.getUserId());
            }
        }
        return List.copyOf(accounts);
    }
}

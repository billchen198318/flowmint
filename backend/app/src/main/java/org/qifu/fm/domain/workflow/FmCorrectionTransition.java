package org.qifu.fm.domain.workflow;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

import org.flowable.bpmn.model.FlowNode;
import org.flowable.bpmn.model.ParallelGateway;
import org.flowable.bpmn.model.UserTask;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.runtime.Execution;
import org.flowable.task.api.DelegationState;
import org.flowable.task.api.Task;
import org.qifu.base.exception.ServiceException;

public final class FmCorrectionTransition {
    private FmCorrectionTransition() {}

    public static void move(RuntimeService runtime, RepositoryService repository, TaskService tasks,
            Task task, String target, Predicate<Task> waitingForAddSign) throws ServiceException {
        String id = task.getProcessInstanceId();
        var branches = runtime.createExecutionQuery().parentId(id).list();
        var change = runtime.createChangeActivityStateBuilder().processInstanceId(id);
        if (branches.size() <= 1) {
            change.moveActivityIdTo(task.getTaskDefinitionKey(), target).changeState();
            return;
        }

        // A completed branch can still be parked at the join without a user task.
        var model = repository.getBpmnModel(task.getProcessDefinitionId());
        var active = new HashSet<String>();
        for (var branch : branches) {
            var node = model.getFlowElement(branch.getActivityId());
            if (!(node instanceof UserTask || node instanceof ParallelGateway)
                    || (node instanceof UserTask && active.contains(branch.getActivityId()))
                    || runtime.createExecutionQuery().parentId(branch.getId()).count() != 0) {
                throw new ServiceException("流程仍有其他執行中的工作，無法整批退回補件");
            }
            active.add(branch.getActivityId());
        }
        if (!(model.getFlowElement(target) instanceof UserTask user)
                || !canRestart(user, active)) {
            throw new ServiceException("平行簽核須退回至分流前的補件節點");
        }
        for (Task sibling : tasks.createTaskQuery().processInstanceId(id).list()) {
            if (DelegationState.PENDING.equals(sibling.getDelegationState()) || waitingForAddSign.test(sibling)) {
                throw new ServiceException("其他分支仍在加簽或委託中，請先完成後再退回");
            }
        }
        change.moveExecutionsToSingleActivityId(branches.stream().map(Execution::getId).toList(), target)
                .changeState();
    }

    private static boolean canRestart(UserTask target, Set<String> active) {
        for (var node : reachableBeforeJoin(target)) {
            if (node instanceof ParallelGateway && node.getIncomingFlows().size() == 1
                    && node.getOutgoingFlows().size() > 1
                    && reachableBeforeJoin(node).stream().map(FlowNode::getId).toList().containsAll(active)) {
                return true;
            }
        }
        return false;
    }

    private static Set<FlowNode> reachableBeforeJoin(FlowNode start) {
        var queue = new ArrayDeque<FlowNode>();
        var visited = new HashSet<FlowNode>();
        queue.add(start);
        while (!queue.isEmpty()) {
            var node = queue.remove();
            if (!visited.add(node)) continue;
            if (node instanceof ParallelGateway && node.getIncomingFlows().size() > 1) continue;
            for (var flow : node.getOutgoingFlows()) {
                if (flow.getTargetFlowElement() instanceof FlowNode next) queue.add(next);
            }
        }
        return visited;
    }
}

package org.qifu.fm.flowable;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.flowable.task.service.delegate.DelegateTask;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.entity.TbAccount;
import org.qifu.core.service.IAccountService;
import org.qifu.fm.domain.incident.FmAssignmentIncidentRecorder;
import org.qifu.fm.domain.notification.FmNotificationPublisher;
import org.qifu.fm.domain.resolver.IFmAssignmentResolverService;
import org.qifu.fm.dto.command.FmAssignmentSnapshotCommand;
import org.qifu.fm.dto.view.FmResolverCandidateView;
import org.qifu.fm.dto.view.FmResolverPreviewView;
import org.qifu.fm.entity.FmTaskAssignmentRule;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.entity.FmWorkflowDelegation;
import org.qifu.fm.logic.IFmRuntimeAuditLogicService;
import org.qifu.fm.service.IFmTaskActionService;
import org.qifu.fm.service.IFmTaskAssignmentRuleService;
import org.qifu.fm.service.IFmTaskPolicyService;
import org.qifu.fm.service.IFmWorkflowDelegationService;
import tools.jackson.databind.ObjectMapper;

class FmLeaveAssignmentTest {
    private FmWorkflowDelegation grant(String scope) {
        var d = new FmWorkflowDelegation();
        d.setTenantId("T");
        d.setPrincipalAccount("A");
        d.setProhibitSelfApproval("N");
        d.setDelegateAccount("B");
        d.setDelegationId("D");
        d.setScopeType(scope);
        d.setScopeRefId("P");
        d.setStatus("ACTIVE");
        d.setEffectiveFrom(new Date(100));
        d.setEffectiveTo(new Date(200));
        return d;
    }

    @Test
    void onlyExplicitLeaveGrantsApplyWithinHalfOpenInterval() {
        for (String scope : List.of("ALL", "PROCESS", "APPROVAL_GROUP")) {
            assertFalse(FmLeaveAssignment.applies(grant(scope), "P", Set.of("P"), new Date(100)));
        }
        var d = grant("LEAVE_PROCESS");
        assertFalse(FmLeaveAssignment.applies(d, "P", Set.of(), new Date(99)));
        assertTrue(FmLeaveAssignment.applies(d, "P", Set.of(), new Date(100)));
        assertFalse(FmLeaveAssignment.applies(d, "Q", Set.of(), new Date(150)));
        assertFalse(FmLeaveAssignment.applies(d, "P", Set.of(), new Date(200)));
        d.setScopeType("LEAVE_APPROVAL_GROUP");
        assertFalse(FmLeaveAssignment.applies(d, "P", Set.of("other"), new Date(150)));
        assertTrue(FmLeaveAssignment.applies(d, "Q", Set.of("P"), new Date(150)));
        d.setStatus("INACTIVE");
        assertFalse(FmLeaveAssignment.applies(d, "Q", Set.of("P"), new Date(150)));
    }

    @Test
    void ambiguousOrInactiveProxyCannotReceiveTask() throws Exception {
        var service = mock(IFmWorkflowDelegationService.class);
        var rows = new DefaultResult<List<FmWorkflowDelegation>>();
        when(service.selectListByParams(any())).thenReturn(rows);
        var leave = new FmLeaveAssignment(service, mock(IFmAssignmentResolverService.class), null);
        rows.setValue(List.of(grant("LEAVE_ALL"), grant("LEAVE_PROCESS")));
        assertThrows(ServiceException.class, () -> leave.find("T", "P", "A", Set.of(), new Date(150)));
        rows.setValue(List.of(grant("LEAVE_ALL")));
        assertThrows(ServiceException.class, () -> leave.find("T", "P", "A", Set.of(), new Date(150)));
        assertNull(leave.find("other", "P", "A", Set.of(), new Date(150)));
    }

    @Test
    void sameProxyCannotTakeTwoParallelVotes() throws Exception {
        var service = mock(IFmWorkflowDelegationService.class);
        var rows = new DefaultResult<List<FmWorkflowDelegation>>();
        var other = grant("LEAVE_PROCESS");
        other.setPrincipalAccount("C");
        rows.setValue(List.of(grant("LEAVE_ALL"), other));
        when(service.selectListByParams(any())).thenReturn(rows);
        var leave = new FmLeaveAssignment(service, null, null);
        assertThrows(ServiceException.class, () -> leave.checkParallelTarget(
                "T", "P", "A", "B", Set.of("A", "C"), Map.of(), new Date(150)));
        leave.checkParallelTarget("T", "Q", "A", "B", Set.of("A", "C"), Map.of(), new Date(150));
    }

    @Test
    @SuppressWarnings("unchecked")
    void candidateUsesOriginalAuthorityAndNotifiesProxyButBlocksSelfApproval() throws Exception {
        var service = mock(IFmWorkflowDelegationService.class);
        var rows = new DefaultResult<List<FmWorkflowDelegation>>();
        var d = grant("LEAVE_APPROVAL_GROUP");
        d.setEffectiveTo(new Date(Long.MAX_VALUE));
        rows.setValue(List.of(d));
        when(service.selectListByParams(any())).thenReturn(rows);
        IAccountService<TbAccount, String> accounts = mock(IAccountService.class);
        var user = new TbAccount();
        user.setOnJob("Y");
        var result = new DefaultResult<TbAccount>();
        result.setValue(user);
        when(accounts.selectByUniqueKey(any())).thenReturn(result);
        var resolver = mock(IFmAssignmentResolverService.class);
        when(resolver.isActiveEmployee("T", "B")).thenReturn(true);
        var leave = new FmLeaveAssignment(service, resolver, accounts);
        var policies = mock(IFmTaskPolicyService.class);
        var policy = new FmTaskPolicy();
        policy.setTaskDefKey("approve");
        policy.setAssignmentMode("CANDIDATE");
        policy.setSelfApprovalPolicy("INCIDENT");
        policy.setDuplicatePolicy("KEEP_EACH_LEVEL");
        when(policies.findByVersion("T", "P", 1)).thenReturn(List.of(policy));
        var rules = mock(IFmTaskAssignmentRuleService.class);
        var rule = new FmTaskAssignmentRule();
        rule.setTaskDefKey("approve");
        rule.setStatus("ACTIVE");
        rule.setResolverType("APPROVAL_GROUP");
        rule.setResolverConfig("{\"approvalGroupId\":\"P\"}");
        when(rules.findByVersion("T", "P", 1)).thenReturn(List.of(rule));
        var original = new FmResolverCandidateView("E1", "A", "Alice");
        when(resolver.resolve(any(), any(), any())).thenReturn(new FmResolverPreviewView(
                "approve", 1, "APPROVAL_GROUP", "RESOLVED", "", List.of(original)));
        var audit = mock(IFmRuntimeAuditLogicService.class);
        var incidents = mock(FmAssignmentIncidentRecorder.class);
        var notifications = mock(FmNotificationPublisher.class);
        var listener = new FmTaskAssignmentListener(rules, policies, resolver, audit, incidents,
                notifications, mock(IFmTaskActionService.class), leave, new ObjectMapper());
        var task = mock(DelegateTask.class);
        when(task.getTaskDefinitionKey()).thenReturn("approve");
        when(task.getVariable("flowmintTenantId")).thenReturn("T");
        when(task.getVariable("flowmintProcessDefId")).thenReturn("P");
        when(task.getVariable("flowmintProcessVersionNo")).thenReturn(1);
        when(task.getVariable("flowmintFormDataId")).thenReturn("F");
        when(task.getVariable("flowmintInitiatorAccount")).thenReturn("X");
        listener.notify(task);
        verify(task).addCandidateUsers(Set.of("B"));
        verify(notifications).taskAssigned(eq("T"), any(), any(), eq(List.of("B")), eq("X"), any());
        var snapshot = ArgumentCaptor.forClass(FmAssignmentSnapshotCommand.class);
        verify(audit).recordAssignmentSnapshot(snapshot.capture(), any());
        assertEquals(List.of(original), snapshot.getValue().candidates());
        assertEquals(Map.of("A", "B"), snapshot.getValue().leaveAssignees());
        when(task.getVariable("flowmintInitiatorAccount")).thenReturn("B");
        listener.notify(task);
        verify(incidents).record(any());
        verify(task, times(1)).addCandidateUsers(any());
        policy.setSelfApprovalPolicy("ALLOW");
        d.setProhibitSelfApproval("Y");
        listener.notify(task);
        verify(incidents, times(2)).record(any());
        verify(task, times(1)).addCandidateUsers(any());
        verify(notifications, times(1)).taskAssigned(any(), any(), any(), any(), any(), any());
        Map<String, Object> variables = Map.of("flowmintInitiatorAccount", "B",
                "flowmintStarterAccount", "X");
        assertThrows(ServiceException.class, () -> listener.planRetry(
                "T", "P", 1, "I", policy, variables, null, new Date()));
        d.setProhibitSelfApproval("N");
        var retry = listener.planRetry("T", "P", 1, "I", policy, variables, null, new Date());
        assertEquals(Set.of("B"), retry.targets());
        var path = new ObjectMapper().readTree(retry.path());
        assertEquals("N", path.path("prohibitSelfApproval").path("A").asString());
        assertEquals("B", path.path("applicantAccount").asString());
        assertEquals("X", path.path("starterAccount").asString());
        listener.notify(task);
        verify(task, times(2)).addCandidateUsers(Set.of("B"));
        for (String node : List.of("SKIP_TO_NEXT", "REQUIRE_ALTERNATE", "INCIDENT")) {
            policy.setSelfApprovalPolicy(node);
            assertThrows(ServiceException.class, () -> listener.planRetry(
                    "T", "P", 1, "I", policy, variables, null, new Date()));
        }
        policy.setSelfApprovalPolicy("ALLOW");
        d.setProhibitSelfApproval("Y");
        when(task.getVariable("flowmintInitiatorAccount")).thenReturn("X");
        listener.notify(task);
        verify(task, times(3)).addCandidateUsers(Set.of("B"));
        d.setProhibitSelfApproval(null);
        listener.notify(task);
        verify(incidents, times(3)).record(any());
    }
}

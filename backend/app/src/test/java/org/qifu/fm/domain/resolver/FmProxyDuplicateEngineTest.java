package org.qifu.fm.domain.resolver;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.entity.TbAccount;
import org.qifu.core.service.IAccountService;
import org.qifu.fm.domain.incident.FmAssignmentIncidentRecorder;
import org.qifu.fm.domain.notification.FmNotificationPublisher;
import org.qifu.fm.dto.command.FmAssignmentSnapshotCommand;
import org.qifu.fm.entity.FmTaskAction;
import org.qifu.fm.entity.FmTaskAssignmentRule;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.entity.FmWorkflowDelegation;
import org.qifu.fm.flowable.FmLeaveAssignment;
import org.qifu.fm.flowable.FmTaskAssignmentListener;
import org.qifu.fm.logic.IFmRuntimeAuditLogicService;
import org.qifu.fm.service.*;
import tools.jackson.databind.ObjectMapper;

class FmProxyDuplicateEngineTest {
    private static <T> DefaultResult<T> result(T value) {
        var result = new DefaultResult<T>();
        result.setValue(value);
        return result;
    }

    @Test
    @SuppressWarnings("unchecked")
    void proxyIsAlsoAnOriginalApproverAtNextStep() throws Exception {
        var resolver = FmManagerSourceResolverTest.managerResolver(Map.of(), Map.of());
        var grant = new FmWorkflowDelegation();
        grant.setTenantId("tenant");
        grant.setPrincipalAccount("A");
        grant.setDelegateAccount("B");
        grant.setDelegationId("leaveAB");
        grant.setProhibitSelfApproval("Y");
        grant.setStatus("ACTIVE");
        grant.setScopeType("LEAVE_PROCESS");
        grant.setScopeRefId("P");
        grant.setEffectiveFrom(new Date(0));
        grant.setEffectiveTo(new Date(Long.MAX_VALUE));
        var grants = mock(IFmWorkflowDelegationService.class);
        when(grants.selectListByParams(anyMap())).thenReturn(result(List.of(grant)));
        IAccountService<TbAccount, String> accounts = mock(IAccountService.class);
        var proxy = new TbAccount();
        proxy.setAccount("B");
        proxy.setOnJob("Y");
        when(accounts.selectByUniqueKey(any())).thenReturn(result(proxy));
        var policies = mock(IFmTaskPolicyService.class);
        var rules = mock(IFmTaskAssignmentRuleService.class);
        var policyList = new ArrayList<FmTaskPolicy>();
        var ruleList = new ArrayList<FmTaskAssignmentRule>();
        for (String key : List.of("first", "second")) {
            var policy = new FmTaskPolicy();
            policy.setTaskDefKey(key);
            policy.setAssignmentMode("ASSIGNEE");
            policy.setSelfApprovalPolicy("ALLOW");
            policy.setDuplicatePolicy("KEEP_EACH_LEVEL");
            policyList.add(policy);
            var rule = new FmTaskAssignmentRule();
            rule.setTenantId("tenant");
            rule.setTaskDefKey(key);
            rule.setStatus("ACTIVE");
            rule.setResolverType("FIXED_ACCOUNT");
            rule.setResolverConfig("{\"accounts\":[\"A\"]}");
            rule.setRuleSeq(1);
            rule.setMaxResults(2);
            ruleList.add(rule);
        }
        when(policies.findByVersion("tenant", "P", 1)).thenReturn(policyList);
        when(rules.findByVersion("tenant", "P", 1)).thenReturn(ruleList);
        var audit = mock(IFmRuntimeAuditLogicService.class);
        var snapshots = new ArrayList<FmAssignmentSnapshotCommand>();
        when(audit.recordAssignmentSnapshot(any(), any())).thenAnswer(call -> {
            snapshots.add(call.getArgument(0));
            return "s" + snapshots.size();
        });
        var incidents = mock(FmAssignmentIncidentRecorder.class);
        var errors = new ArrayList<FmAssignmentIncidentRecorder.IncidentCommand>();
        when(incidents.record(any())).thenAnswer(call -> {
            errors.add(call.getArgument(0));
            return "blocked";
        });
        var actions = mock(IFmTaskActionService.class);
        List<FmTaskAction> history = new ArrayList<>();
        when(actions.selectListByParams(anyMap(), eq("ACTION_DATE"), eq("ASC"))).thenReturn(result(history));
        when(actions.approvedLeavePrincipals(eq("tenant"), anyString(), eq(List.of("vote"))))
                .thenReturn(List.of("A"));
        var listener = new FmTaskAssignmentListener(rules, policies, resolver, audit, incidents,
                mock(FmNotificationPublisher.class), actions,
                new FmLeaveAssignment(grants, resolver, accounts), new ObjectMapper());
        var engine = FmManagerChangeEngineTest.engine(listener);
        try {
            var runtime = engine.getRuntimeService();
            var tasks = engine.getTaskService();
            for (String policy : List.of("KEEP_EACH_LEVEL", "MERGE_CONSECUTIVE", "SKIP_ALREADY_APPROVED")) {
                for (boolean alternative : List.of(false, true)) {
                    history.clear();
                    snapshots.clear();
                    errors.clear();
                    policyList.getLast().setDuplicatePolicy(policy);
                    policyList.getLast().setAssignmentMode(alternative ? "CANDIDATE" : "ASSIGNEE");
                    ruleList.getLast().setResolverConfig(alternative
                            ? "{\"accounts\":[\"B\",\"C\"]}" : "{\"accounts\":[\"B\"]}");
                    String id = runtime.startProcessInstanceByKey("change",
                            FmManagerChangeEngineTest.startVariables()).getId();
                    var first = tasks.createTaskQuery().processInstanceId(id).singleResult();
                    assertEquals("B", first.getAssignee());
                    assertEquals(Map.of("A", "B"), snapshots.getFirst().leaveAssignees());
                    var vote = new FmTaskAction();
                    vote.setTaskActionId("vote");
                    vote.setActionType("APPROVE");
                    vote.setActorAccount(first.getAssignee());
                    vote.setOutcome("APPROVED");
                    history.add(vote);
                    tasks.complete(first.getId());
                    var next = tasks.createTaskQuery().processInstanceId(id).singleResult();
                    assertEquals("second", next.getTaskDefinitionKey());
                    boolean keep = "KEEP_EACH_LEVEL".equals(policy);
                    if (!alternative && !keep) {
                        assertNull(next.getAssignee());
                        assertEquals("FLOWMINT_INCIDENT:blocked", next.getCategory());
                        assertEquals(1, errors.size());
                        assertEquals("RESOLVER_FAILED", errors.getFirst().errorCode());
                        assertTrue(errors.getFirst().errorMessage().contains("重複簽核"));
                        assertTrue(errors.getFirst().errorMessage().contains(policy));
                        assertEquals(1, snapshots.size());
                        runtime.deleteProcessInstance(id, "QA cleanup");
                        continue;
                    }
                    assertTrue(errors.isEmpty());
                    assertEquals(2, snapshots.size());
                    var step = new ObjectMapper().readTree(snapshots.getLast().resolutionContext()).get(0);
                    if (keep) {
                        assertFalse(step.has("excludedDuplicateAccounts"));
                    } else {
                        assertEquals(policy, step.path("duplicatePolicy").asString());
                        assertEquals(1, step.path("excludedDuplicateAccounts").size());
                        assertEquals("B", step.path("excludedDuplicateAccounts").get(0).asString());
                        assertEquals("C", snapshots.getLast().candidates().getFirst().account());
                    }
                    assertEquals(keep ? 1 : 0, tasks.createTaskQuery().taskId(next.getId())
                            .taskCandidateOrAssigned("B").count());
                    if (alternative) {
                        assertEquals(1, tasks.createTaskQuery().taskId(next.getId()).taskCandidateUser("C").count());
                        tasks.claim(next.getId(), "C");
                    } else {
                        assertEquals("B", next.getAssignee());
                    }
                    tasks.complete(next.getId());
                    assertEquals(0, runtime.createProcessInstanceQuery().processInstanceId(id).count());
                }
            }
            var self = FmManagerChangeEngineTest.startVariables();
            self.put("flowmintInitiatorAccount", "B");
            errors.clear();
            String id = runtime.startProcessInstanceByKey("change", self).getId();
            assertEquals("LEAVE_SELF_DENIED", errors.getFirst().errorCode());
            assertNull(tasks.createTaskQuery().processInstanceId(id).singleResult().getAssignee());
            runtime.deleteProcessInstance(id, "QA cleanup");
        } finally {
            engine.close();
        }
    }
}

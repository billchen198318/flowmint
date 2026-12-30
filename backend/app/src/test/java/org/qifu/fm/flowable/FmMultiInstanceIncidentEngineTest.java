package org.qifu.fm.flowable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import org.flowable.engine.impl.el.ProcessExpressionManager;
import org.flowable.engine.ProcessEngineConfiguration;
import org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.junit.jupiter.api.Test;
import org.qifu.fm.domain.incident.FmAssignmentIncidentRecorder;
import org.qifu.fm.domain.notification.FmNotificationPublisher;
import org.qifu.fm.domain.resolver.IFmAssignmentResolverService;
import org.qifu.fm.domain.workflow.FmDataActionTaskPublishValidator;
import org.qifu.fm.dto.view.FmResolverCandidateView;
import org.qifu.fm.dto.view.FmResolverPreviewView;
import org.qifu.fm.entity.FmProcessVersion;
import org.qifu.fm.entity.FmTaskAssignmentRule;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.entity.FmTaskAction;
import org.qifu.base.model.DefaultResult;
import org.qifu.fm.logic.IFmRuntimeAuditLogicService;
import org.qifu.fm.logic.impl.FmProcessDefLogicServiceImpl;
import org.qifu.fm.service.IFmTaskActionService;
import org.qifu.fm.service.IFmTaskAssignmentRuleService;
import org.qifu.fm.service.IFmTaskPolicyService;

import tools.jackson.databind.ObjectMapper;

class FmMultiInstanceIncidentEngineTest {

    @Test
    void failedPreflightCanRetryIntoAllAssignments() throws Exception {
        runRecovery("ALL", 2, false);
        runRecovery("SEQUENTIAL", 1, false);
    }

    @Test
    void resubmissionRebuildsApprovalSeatsAcrossThreshold() throws Exception {
        runRecovery("ALL", 2, true);
    }

    private void runRecovery(String mode, int initialTaskCount, boolean correction) throws Exception {
        IFmTaskPolicyService policies = mock(IFmTaskPolicyService.class);
        IFmTaskAssignmentRuleService rules = mock(IFmTaskAssignmentRuleService.class);
        IFmAssignmentResolverService resolver = mock(IFmAssignmentResolverService.class);
        FmAssignmentIncidentRecorder incidents = mock(FmAssignmentIncidentRecorder.class);
        FmTaskPolicy policy = new FmTaskPolicy();
        policy.setTaskDefKey("approval");
        policy.setAssignmentMode(mode);
        policy.setSelfApprovalPolicy("ALLOW");
        policy.setDuplicatePolicy("KEEP_EACH_LEVEL");
        when(policies.findByVersion("T1", "P1", 1)).thenReturn(List.of(policy));
        when(rules.findByVersion("T1", "P1", 1)).thenReturn(List.of());
        when(incidents.record(any())).thenReturn("INC1");
        IFmTaskActionService actions = mock(IFmTaskActionService.class);
        FmLeaveAssignment leave = mock(FmLeaveAssignment.class);
        var grant = new org.qifu.fm.entity.FmWorkflowDelegation();
        grant.setProhibitSelfApproval("N");
        grant.setDelegateAccount("proxy");
        grant.setDelegationId("D1");
        when(leave.find(any(), any(), any(), any(), any())).thenAnswer(invocation ->
                "alice".equals(invocation.getArgument(2)) ? grant : null);
        FmTaskAssignmentListener listener = new FmTaskAssignmentListener(
                rules, policies, resolver, mock(IFmRuntimeAuditLogicService.class),
                incidents, mock(FmNotificationPublisher.class),
                actions, leave, new ObjectMapper());

        FmProcessDefLogicServiceImpl publisher = new FmProcessDefLogicServiceImpl(
                null, null, null, null, null, policies, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null,
                mock(FmDataActionTaskPublishValidator.class), null, null, false, null);
        FmProcessVersion version = new FmProcessVersion();
        version.setTenantId("T1");
        version.setProcessDefId("P1");
        version.setVersionNo(1);
        version.setBpmnXml("""
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                  targetNamespace="FlowMint">
                  <process id="miIncidentTest" isExecutable="true">
                    <startEvent id="start" />
                    <userTask id="approval" name="Approval" />
                    <endEvent id="end" />
                    <sequenceFlow id="f1" sourceRef="start" targetRef="approval" />
                    <sequenceFlow id="f2" sourceRef="approval" targetRef="end" />
                  </process>
                </definitions>
                """);
        if (correction) {
            version.setBpmnXml(version.getBpmnXml().replace("<endEvent", """
                    <userTask id="correction" name="Revise"/>
                    <sequenceFlow id="again" sourceRef="correction" targetRef="approval"/>
                    <endEvent"""));
        }
        Method method = FmProcessDefLogicServiceImpl.class
                .getDeclaredMethod("runtimeBpmnXml", FmProcessVersion.class);
        method.setAccessible(true);
        String runtimeXml = (String) method.invoke(publisher, version);
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl) ProcessEngineConfiguration
                .createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:mem:flowmint-mi-incident-" + mode + correction
                        + ";DB_CLOSE_DELAY=-1")
                .setDatabaseSchemaUpdate("true")
                .setAsyncExecutorActivate(false);
        configuration.setExpressionManager(new ProcessExpressionManager(Map.of(
                "fmTaskAssignmentListener", listener,
                "fmMultiInstancePreflightDelegate", new FmMultiInstancePreflightDelegate(listener),
                "fmMultiInstanceIncidentListener", new FmMultiInstanceIncidentListener(
                        incidents, new ObjectMapper()))));
        var engine = configuration.buildProcessEngine();
        try {
            engine.getRepositoryService().createDeployment()
                    .addString("miIncidentTest.bpmn20.xml", runtimeXml).deploy();
            Map<String, Object> variables = Map.of(
                            "flowmintTenantId", "T1",
                            "flowmintProcessDefId", "P1",
                            "flowmintProcessVersionNo", 1,
                            "flowmintInitiatorAccount", "applicant",
                            "flowmintFormDataId", "FD1");
            if (correction) {
                checkCorrection(engine, variables, policy, policies, rules, resolver, actions);
                return;
            }
            var instance = engine.getRuntimeService().startProcessInstanceByKey(
                    "miIncidentTest", variables);
            var incidentTasks = engine.getTaskService().createTaskQuery()
                    .processInstanceId(instance.getId()).list();
            assertEquals(1, incidentTasks.size());
            assertEquals("approval__fmMiIncident",
                    incidentTasks.getFirst().getTaskDefinitionKey());
            assertEquals("FLOWMINT_INCIDENT:INC1", incidentTasks.getFirst().getCategory());

            FmTaskAssignmentRule rule = new FmTaskAssignmentRule();
            rule.setTaskDefKey("approval");
            rule.setStatus("ACTIVE");
            rule.setRuleSeq(1);
            rule.setResolverType("STATIC");
            when(rules.findByVersion("T1", "P1", 1)).thenReturn(List.of(rule));
            when(resolver.resolve(any(), any(), any())).thenReturn(
                    new FmResolverPreviewView("approval", 1, "STATIC", "RESOLVED", "",
                            List.of(new FmResolverCandidateView("E1", "alice", "Alice"),
                                    new FmResolverCandidateView("E2", "bob", "Bob"))));
            engine.getTaskService().complete(incidentTasks.getFirst().getId());
            var approvalTasks = engine.getTaskService().createTaskQuery()
                    .processInstanceId(instance.getId()).list();
            assertEquals(initialTaskCount, approvalTasks.size());
            assertEquals(1, approvalTasks.stream().filter(t -> "proxy".equals(t.getAssignee())).count());
            approvalTasks.forEach(task -> {
                assertEquals("approval", task.getTaskDefinitionKey());
                assertNotNull(task.getId());
            });
            if ("SEQUENTIAL".equals(mode)) {
                String firstId = approvalTasks.getFirst().getId();
                engine.getTaskService().complete(firstId);
                var nextTasks = engine.getTaskService().createTaskQuery()
                        .processInstanceId(instance.getId()).list();
                assertEquals(1, nextTasks.size());
                assertEquals("approval", nextTasks.getFirst().getTaskDefinitionKey());
                assertEquals("bob", nextTasks.getFirst().getAssignee());

                rule.setResolverType("APPROVAL_AUTHORITY");
                when(resolver.resolve(any(), any(), any())).thenReturn(
                        new FmResolverPreviewView("approval", 1, "APPROVAL_AUTHORITY",
                                "NOT_FOUND", "核決規則序號 2 找不到主管", List.of()));
                var missingLevel = engine.getRuntimeService().startProcessInstanceByKey(
                        "miIncidentTest", variables);
                assertEquals("approval__fmMiIncident", engine.getTaskService().createTaskQuery()
                        .processInstanceId(missingLevel.getId()).singleResult().getTaskDefinitionKey());
                policy.setDuplicatePolicy("SKIP_ALREADY_APPROVED");
                var candidates = List.of(new FmResolverCandidateView("E1", "alice", "Alice"),
                        new FmResolverCandidateView("E2", "bob", "Bob"));
                when(resolver.resolve(any(), any(), any())).thenReturn(
                        new FmResolverPreviewView("approval", 1, "APPROVAL_AUTHORITY",
                                "RESOLVED", "", candidates, true));
                var history = new DefaultResult<List<FmTaskAction>>();
                when(actions.selectListByParams(any(), any(), any())).thenReturn(history);
                FmTaskAction alice = new FmTaskAction();
                alice.setActionType("APPROVE");
                alice.setActorAccount("alice");
                alice.setOutcome("APPROVED");
                history.setValue(List.of(alice));
                var delegated = new FmTaskAction();
                delegated.setActorAccount("proxy");
                delegated.setActionType("APPROVE");
                delegated.setOutcome("APPROVED");
                delegated.setTaskActionId("delegated");
                when(actions.approvedLeavePrincipals(any(), any(), any())).thenReturn(List.of("alice"));
                history.setValue(List.of(delegated));
                var delegatedInstance = engine.getRuntimeService().startProcessInstanceByKey(
                        "miIncidentTest", variables);
                assertEquals("bob", engine.getTaskService().createTaskQuery()
                        .processInstanceId(delegatedInstance.getId()).singleResult().getAssignee());

                String legacy = version.getBpmnXml().replace("miIncidentTest", "legacy")
                        .replace("targetNamespace=", "xmlns:flowable=\"http://flowable.org/bpmn\" targetNamespace=")
                        .replace("name=\"Approval\" />", """
                                name="Approval">
                                  <extensionElements>
                                    <flowable:taskListener event="create" delegateExpression="${fmTaskAssignmentListener}"/>
                                  </extensionElements>
                                  <multiInstanceLoopCharacteristics isSequential="true"
                                    flowable:collection="${fmTaskAssignmentListener.multiInstanceAccounts(execution, 'approval')}"
                                    flowable:elementVariable="flowmintAssignee"/>
                                </userTask>
                                """);
                engine.getRepositoryService().createDeployment().addString("legacy.bpmn20.xml", legacy).deploy();
                history.setValue(List.of());
                var old = engine.getRuntimeService().startProcessInstanceByKey("legacy", variables);
                var first = engine.getTaskService().createTaskQuery().processInstanceId(old.getId()).singleResult();
                assertEquals("proxy", first.getAssignee());
                history.setValue(List.of(delegated));
                engine.getTaskService().complete(first.getId());
                assertEquals("bob", engine.getTaskService().createTaskQuery()
                        .processInstanceId(old.getId()).singleResult().getAssignee());

                history.setValue(List.of(alice));
                var partial = engine.getRuntimeService().startProcessInstanceByKey(
                        "miIncidentTest", variables);
                assertEquals(List.of("bob"), engine.getRuntimeService().getVariable(
                        partial.getId(), FmTaskAssignmentListener.VARIABLE_MI_ACCOUNTS));
                FmTaskAction bob = new FmTaskAction();
                bob.setActionType("APPROVE");
                bob.setActorAccount("bob");
                bob.setOutcome("APPROVED");
                history.setValue(List.of(alice, bob));
                var done = engine.getRuntimeService().startProcessInstanceByKey(
                        "miIncidentTest", variables);
                assertEquals(0, engine.getRuntimeService().createProcessInstanceQuery()
                        .processInstanceId(done.getId()).count());
                var resubmit = new FmTaskAction();
                resubmit.setActionType("RESUBMIT");
                history.setValue(List.of(alice, bob, resubmit));
                var revised = engine.getRuntimeService().startProcessInstanceByKey(
                        "miIncidentTest", variables);
                assertEquals(List.of("alice", "bob"), engine.getRuntimeService().getVariable(
                        revised.getId(), FmTaskAssignmentListener.VARIABLE_MI_ACCOUNTS));
                policy.setDuplicatePolicy("MERGE_CONSECUTIVE");
                history.setValue(List.of(alice, resubmit, bob, resubmit));
                var repeated = engine.getRuntimeService().startProcessInstanceByKey(
                        "miIncidentTest", variables);
                assertEquals(List.of("alice", "bob"), engine.getRuntimeService().getVariable(
                        repeated.getId(), FmTaskAssignmentListener.VARIABLE_MI_ACCOUNTS));
                history.setValue(List.of(alice, resubmit, bob));
                var consecutive = engine.getRuntimeService().startProcessInstanceByKey(
                        "miIncidentTest", variables);
                assertEquals(List.of("alice"), engine.getRuntimeService().getVariable(
                        consecutive.getId(), FmTaskAssignmentListener.VARIABLE_MI_ACCOUNTS));
                policy.setDuplicatePolicy("SKIP_ALREADY_APPROVED");
                history.setValue(List.of(alice, bob));
                policy.setSelfApprovalPolicy("SKIP_TO_NEXT");
                var selfVariables = new java.util.HashMap<>(variables);
                selfVariables.put("flowmintInitiatorAccount", "alice");
                var self = engine.getRuntimeService().startProcessInstanceByKey(
                        "miIncidentTest", selfVariables);
                assertEquals("approval__fmMiIncident", engine.getTaskService().createTaskQuery()
                        .processInstanceId(self.getId()).singleResult().getTaskDefinitionKey());

                when(resolver.resolve(any(), any(), any())).thenReturn(
                        new FmResolverPreviewView("approval", 1, "APPROVAL_AUTHORITY",
                                "RESOLVED", "", candidates, false));
                var incomplete = engine.getRuntimeService().startProcessInstanceByKey(
                        "miIncidentTest", variables);
                assertEquals("approval__fmMiIncident", engine.getTaskService().createTaskQuery()
                        .processInstanceId(incomplete.getId()).singleResult().getTaskDefinitionKey());
            }
        } finally {
            engine.close();
        }
    }

    private void checkCorrection(org.flowable.engine.ProcessEngine engine, Map<String, Object> variables,
            FmTaskPolicy policy, IFmTaskPolicyService policies, IFmTaskAssignmentRuleService rules,
            IFmAssignmentResolverService resolver, IFmTaskActionService actions) throws Exception {
        policy.setDuplicatePolicy("SKIP_ALREADY_APPROVED");
        var revise = new FmTaskPolicy();
        revise.setTaskDefKey("correction");
        revise.setAssignmentMode("ASSIGNEE");
        revise.setSelfApprovalPolicy("ALLOW");
        when(policies.findByVersion("T1", "P1", 1)).thenReturn(List.of(policy, revise));
        var approval = new FmTaskAssignmentRule();
        approval.setTaskDefKey("approval");
        approval.setRuleSeq(1);
        approval.setStatus("ACTIVE");
        approval.setResolverType("APPROVAL_AUTHORITY");
        var applicant = new FmTaskAssignmentRule();
        applicant.setTaskDefKey("correction");
        applicant.setRuleSeq(1);
        applicant.setStatus("ACTIVE");
        applicant.setResolverType("STATIC");
        when(rules.findByVersion("T1", "P1", 1)).thenReturn(List.of(approval, applicant));
        var evaluator = new org.qifu.fm.domain.authority.FmApprovalAuthorityConditionEvaluator(new ObjectMapper());
        var chain = List.of(new FmResolverCandidateView("B", "bob", "Bob"),
                new FmResolverCandidateView("C", "carol", "Carol"),
                new FmResolverCandidateView("D", "david", "David"));
        when(resolver.resolve(any(), any(), any())).thenAnswer(call -> {
            if (call.getArgument(0) == applicant) {
                return new FmResolverPreviewView("correction", 1, "STATIC", "RESOLVED", "",
                        List.of(new FmResolverCandidateView("A", "applicant", "Applicant")));
            }
            boolean high = evaluator.matches("""
                    {"match":"ALL","conditions":[{"field":"form.amount","operator":"GTE","value":10000}]}
                    """, call.getArgument(2));
            return new FmResolverPreviewView("approval", 1, "APPROVAL_AUTHORITY", "RESOLVED", "",
                    high ? chain : chain.subList(0, 2), true);
        });
        var history = new DefaultResult<List<FmTaskAction>>();
        when(actions.selectListByParams(any(), any(), any())).thenReturn(history);
        var runtime = engine.getRuntimeService();
        var tasks = engine.getTaskService();
        String form = FmTaskAssignmentListener.VARIABLE_FORM_DATA;
        for (int amount : List.of(9999, 10000)) {
            history.setValue(List.of());
            var input = new java.util.HashMap<>(variables);
            input.put(form, Map.of("amount", amount));
            String pid = runtime.startProcessInstanceByKey("miIncidentTest", input).getId();
            var first = tasks.createTaskQuery().processInstanceId(pid).list();
            assertEquals(amount == 9999 ? 2 : 3, first.size());
            tasks.complete(tasks.createTaskQuery().processInstanceId(pid).taskAssignee("bob").singleResult().getId());
            var returning = tasks.createTaskQuery().processInstanceId(pid).taskAssignee("carol").singleResult();
            org.qifu.fm.domain.workflow.FmCorrectionTransition.move(runtime, engine.getRepositoryService(),
                    tasks, returning, "correction", task -> false);
            var correction = tasks.createTaskQuery().processInstanceId(pid).singleResult();
            assertEquals("applicant", correction.getAssignee());
            var vote = new FmTaskAction();
            vote.setActorAccount("bob");
            vote.setActionType("APPROVE");
            vote.setOutcome("APPROVED");
            var resubmit = new FmTaskAction();
            resubmit.setActionType("RESUBMIT");
            history.setValue(List.of(vote, resubmit));
            runtime.setVariable(pid, form, Map.of("amount", amount == 9999 ? 10000 : 9999));
            tasks.complete(correction.getId());
            var next = tasks.createTaskQuery().processInstanceId(pid).list();
            var expected = amount == 9999 ? List.of("bob", "carol", "david") : List.of("bob", "carol");
            assertEquals(expected, next.stream().map(t -> t.getAssignee()).sorted().toList());
            for (int i = 0; i < next.size(); i++) {
                var task = next.get(i);
                assertEquals(false, first.stream().anyMatch(old -> old.getId().equals(task.getId())));
                assertEquals(i, runtime.getVariable(task.getExecutionId(), "nrOfCompletedInstances"));
                tasks.complete(task.getId());
            }
            assertEquals(0L, runtime.createProcessInstanceQuery().processInstanceId(pid).count());
        }
    }
}

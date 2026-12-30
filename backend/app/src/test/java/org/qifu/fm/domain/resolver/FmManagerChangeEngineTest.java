package org.qifu.fm.domain.resolver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.flowable.engine.ProcessEngine;
import org.flowable.engine.ProcessEngineConfiguration;
import org.qifu.base.exception.ServiceException;
import org.qifu.fm.domain.runtime.FmFormSubmissionValidator;
import org.qifu.fm.domain.workflow.FmCorrectionTransition;
import org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.flowable.engine.impl.el.ProcessExpressionManager;
import org.junit.jupiter.api.Test;
import org.qifu.fm.domain.incident.FmAssignmentIncidentRecorder;
import org.qifu.fm.domain.notification.FmNotificationPublisher;
import org.qifu.fm.dto.command.FmAssignmentSnapshotCommand;
import org.qifu.fm.entity.FmTaskAssignmentRule;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.flowable.FmLeaveAssignment;
import org.qifu.fm.flowable.FmTaskAssignmentListener;
import org.qifu.fm.logic.IFmRuntimeAuditLogicService;
import org.qifu.fm.service.IFmTaskActionService;
import org.qifu.fm.service.IFmTaskAssignmentRuleService;
import org.qifu.fm.service.IFmTaskPolicyService;

import tools.jackson.databind.ObjectMapper;

class FmManagerChangeEngineTest {
    private ProcessEngine engine(FmAssignmentResolverService resolver,
            List<FmAssignmentSnapshotCommand> snapshots) {
        var audit = mock(IFmRuntimeAuditLogicService.class);
        when(audit.recordAssignmentSnapshot(any(), any())).thenAnswer(call -> {
            snapshots.add(call.getArgument(0));
            return "snapshot-" + snapshots.size();
        });
        return engine(resolver, mock(FmLeaveAssignment.class), audit, mock(IFmTaskPolicyService.class));
    }

    static ProcessEngine engine(FmAssignmentResolverService resolver, FmLeaveAssignment leave,
            IFmRuntimeAuditLogicService audit, IFmTaskPolicyService policies) {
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
            rule.setResolverType("INITIATOR_ORG_HEAD");
            rule.setRuleSeq(1);
            rule.setMaxResults(1);
            ruleList.add(rule);
        }
        var correction = new FmTaskPolicy();
        correction.setTaskDefKey("correction");
        correction.setAssignmentMode("APPLICANT_CORRECTION");
        policyList.add(correction);
        when(policies.findByVersion("tenant", "P", 1)).thenReturn(policyList);
        when(rules.findByVersion("tenant", "P", 1)).thenReturn(ruleList);
        var listener = new FmTaskAssignmentListener(rules, policies, resolver, audit,
                mock(FmAssignmentIncidentRecorder.class), mock(FmNotificationPublisher.class),
                mock(IFmTaskActionService.class), leave, new ObjectMapper());
        return engine(listener);
    }

    static ProcessEngine engine(FmTaskAssignmentListener listener) {
        var config = (ProcessEngineConfigurationImpl) ProcessEngineConfiguration
                .createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:mem:manager-change-" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=-1")
                .setDatabaseSchemaUpdate("true").setAsyncExecutorActivate(false);
        config.setExpressionManager(new ProcessExpressionManager(Map.of("assign", listener)));
        var engine = config.buildProcessEngine();
        try {
            engine.getRepositoryService().createDeployment().addString("change.bpmn20.xml", """
                    <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                        xmlns:flowable="http://flowable.org/bpmn" targetNamespace="QA">
                      <process id="change" isExecutable="true">
                        <startEvent id="start"/>
                        <sequenceFlow id="a" sourceRef="start" targetRef="first"/>
                        <userTask id="correction"><extensionElements>
                          <flowable:taskListener event="create" delegateExpression="${assign}"/>
                        </extensionElements></userTask>
                        <sequenceFlow id="again" sourceRef="correction" targetRef="first"/>
                        <userTask id="first"><extensionElements>
                          <flowable:taskListener event="create" delegateExpression="${assign}"/>
                        </extensionElements></userTask>
                        <sequenceFlow id="b" sourceRef="first" targetRef="second"/>
                        <userTask id="second"><extensionElements>
                          <flowable:taskListener event="create" delegateExpression="${assign}"/>
                        </extensionElements></userTask>
                        <sequenceFlow id="c" sourceRef="second" targetRef="end"/>
                        <endEvent id="end"/>
                      </process>
                    </definitions>
                    """).deploy();
            return engine;
        } catch (RuntimeException e) {
            engine.close();
            throw e;
        }
    }

    static Map<String, Object> startVariables() {
            var vars = new HashMap<String, Object>();
            vars.put("flowmintTenantId", "tenant");
            vars.put("flowmintProcessDefId", "P");
            vars.put("flowmintProcessVersionNo", 1);
            vars.put("flowmintInitiatorAccount", "me");
            vars.put(FmTaskAssignmentListener.VARIABLE_INITIATOR_ORG_UNIT_ID, "own");
            vars.put("flowmintFormDataId", "F1");
            return vars;
    }

    @Test
    void transferDuringCorrectionPreservesApplicationButResolvesCurrentHead() throws Exception {
        var primary = new java.util.concurrent.atomic.AtomicReference<>(
                FmManagerSourceResolverTest.assignment("a", "own", "me"));
        var resolver = FmManagerSourceResolverTest.managerResolver(
                Map.of("own", "original", "other", "newHead"), Map.of(), primary::get);
        var snapshots = new ArrayList<FmAssignmentSnapshotCommand>();
        var engine = engine(resolver, snapshots);
        try {
            var runtime = engine.getRuntimeService();
            var tasks = engine.getTaskService();
            var vars = startVariables();
            var saved = Map.<String, Object>of("applicantAccount", "me",
                    "applicantAssignmentId", "a", "amount", 100);
            String form = FmTaskAssignmentListener.VARIABLE_FORM_DATA;
            String unit = FmTaskAssignmentListener.VARIABLE_INITIATOR_ORG_UNIT_ID;
            vars.put(form, saved);
            String id = runtime.startProcessInstanceByKey("change", vars).getId();
            var first = tasks.createTaskQuery().processInstanceId(id).singleResult();
            assertEquals("original", first.getAssignee());
            FmCorrectionTransition.move(runtime, engine.getRepositoryService(), tasks,
                    first, "correction", task -> false);
            var correction = tasks.createTaskQuery().processInstanceId(id).singleResult();
            assertEquals("correction", correction.getTaskDefinitionKey());
            primary.set(FmManagerSourceResolverTest.assignment("b2", "other", "me"));
            assertEquals("me", tasks.createTaskQuery().taskId(correction.getId()).singleResult().getAssignee());
            assertEquals(saved, runtime.getVariable(id, form));

            String schema = """
                    {"components":[{"type":"select","key":"applicantAccount","dataSrc":"values","data":{"values":[]}},
                     {"type":"select","key":"applicantAssignmentId","dataSrc":"values","data":{"values":[]}},
                     {"type":"number","key":"amount"}]}
                    """;
            var validator = new FmFormSubmissionValidator(new ObjectMapper());
            var revised = new HashMap<>(saved);
            revised.put("amount", 120);
            var switched = new HashMap<>(revised);
            switched.put("applicantAssignmentId", "b2");
            assertThrows(ServiceException.class, () -> validator.validateUpdate(schema, switched, saved));
            validator.validateUpdate(schema, revised, saved);
            runtime.setVariable(id, form, revised);
            tasks.complete(correction.getId());
            for (String key : List.of("first", "second")) {
                var task = tasks.createTaskQuery().processInstanceId(id).singleResult();
                assertEquals(key, task.getTaskDefinitionKey());
                assertEquals("newHead", task.getAssignee());
                assertEquals("own", runtime.getVariable(id, unit));
                assertEquals(revised, runtime.getVariable(id, form));
                tasks.complete(task.getId());
            }
            assertEquals(0, runtime.createProcessInstanceQuery().processInstanceId(id).count());
            assertEquals(List.of("first", "correction", "first", "second"),
                    snapshots.stream().map(FmAssignmentSnapshotCommand::taskDefKey).toList());
            assertEquals("original", snapshots.getFirst().candidates().getFirst().account());
            assertEquals("APPLICANT", snapshots.get(1).resolverType());
            for (var snapshot : snapshots.subList(2, 4)) {
                assertEquals("own", snapshot.sourceOrgUnitId());
                assertEquals("newHead", snapshot.candidates().getFirst().account());
            }
        } finally {
            engine.close();
        }
    }

    @Test
    void onlyNewTasksResolveTheNewDepartmentHead() throws Exception {
        var heads = new HashMap<>(Map.of("own", "original"));
        var resolver = FmManagerSourceResolverTest.managerResolver(heads, Map.of());
        var snapshots = new ArrayList<FmAssignmentSnapshotCommand>();
        var engine = engine(resolver, snapshots);
        try {
            var runtime = engine.getRuntimeService();
            var tasks = engine.getTaskService();
            var vars = startVariables();
            var old = runtime.startProcessInstanceByKey("change", vars);
            var first = tasks.createTaskQuery().processInstanceId(old.getId()).singleResult();
            assertEquals("original", first.getAssignee());
            heads.put("own", "replacement");
            assertEquals("original", tasks.createTaskQuery().taskId(first.getId()).singleResult().getAssignee());
            tasks.complete(first.getId());
            var next = tasks.createTaskQuery().processInstanceId(old.getId()).singleResult();
            assertEquals("second", next.getTaskDefinitionKey());
            assertEquals("replacement", next.getAssignee());
            tasks.complete(next.getId());
            // FlowMint records the assignee in the assignment snapshot at task creation.
            var history = engine.getHistoryService().createHistoricTaskInstanceQuery()
                    .taskId(first.getId()).finished().singleResult();
            assertEquals("first", history.getTaskDefinitionKey());
            assertEquals(history.getId(), snapshots.getFirst().taskId());
            assertEquals("original", snapshots.getFirst().candidates().getFirst().account());
            assertEquals(next.getId(), snapshots.get(1).taskId());
            vars.put("flowmintFormDataId", "F2");
            var fresh = runtime.startProcessInstanceByKey("change", vars);
            for (String key : List.of("first", "second")) {
                var task = tasks.createTaskQuery().processInstanceId(fresh.getId()).singleResult();
                assertEquals(key, task.getTaskDefinitionKey());
                assertEquals("replacement", task.getAssignee());
                tasks.complete(task.getId());
            }
            assertEquals(0, runtime.createProcessInstanceQuery().count());
            assertEquals(first.getId(), snapshots.getFirst().taskId());
            assertEquals(List.of("original", "replacement", "replacement", "replacement"),
                    snapshots.stream().map(s -> s.candidates().getFirst().account()).toList());
        } finally {
            engine.close();
        }
    }
}

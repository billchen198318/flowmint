package org.qifu.fm.domain.resolver;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.model.User;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.domain.attachment.FmAttachmentBindingService;
import org.qifu.fm.domain.incident.FmAssignmentIncidentRecorder;
import org.qifu.fm.domain.notification.FmNotificationPublisher;
import org.qifu.fm.domain.runtime.*;
import org.qifu.fm.domain.tenant.FmTenantStatusGuard;
import org.qifu.fm.domain.workflow.FmCorrectionTransition;
import org.qifu.fm.dto.command.FmTaskActionRequest;
import org.qifu.fm.entity.*;
import org.qifu.fm.flowable.FmLeaveAssignment;
import org.qifu.fm.logic.IFmGroovyCancellationLogicService;
import org.qifu.fm.logic.IFmRuntimeAuditLogicService;
import org.qifu.fm.logic.impl.FmParallelAddSignLifecycleService;
import org.qifu.fm.logic.impl.FmRequestTrackingLogicServiceImpl;
import org.qifu.fm.logic.impl.FmTaskRuntimeLogicServiceImpl;
import org.qifu.fm.service.*;

import tools.jackson.databind.ObjectMapper;

class FmStartProxyExpiryEngineTest {
    private static <T> DefaultResult<List<T>> rows(List<T> values) {
        var result = new DefaultResult<List<T>>();
        result.setValue(values);
        return result;
    }

    @Test
    void expiredStartGrantDoesNotTransferExistingCaseRights() throws Exception {
        var grant = new FmProcessStartProxy();
        grant.setStatus("ACTIVE");
        grant.setScopeType("PROCESS");
        grant.setScopeRefId("P");
        grant.setEffectiveFrom(new Date(100));
        grant.setEffectiveTo(new Date(200));
        var evaluator = new FmProcessStartProxyEvaluator();
        var resolver = FmManagerSourceResolverTest.managerResolver(Map.of("own", "boss"), Map.of());
        var audit = mock(IFmRuntimeAuditLogicService.class);
        var policies = mock(IFmTaskPolicyService.class);
        var engine = FmManagerChangeEngineTest.engine(resolver, mock(FmLeaveAssignment.class), audit, policies);
        try (var users = mockStatic(UserUtils.class)) {
            var user = mock(User.class);
            users.when(UserUtils::getCurrentUser).thenReturn(user);
            var tasks = engine.getTaskService();
            var runtime = engine.getRuntimeService();
            var processes = mock(IFmProcessInstanceService.class);
            var forms = mock(IFmFormDataService.class);
            var members = mock(IFmTenantAccountService.class);
            when(members.selectListByParams(anyMap())).thenReturn(rows(List.of(new FmTenantAccount())));
            var employees = mock(IFmEmployeeService.class);
            when(employees.selectListByParams(anyMap())).thenReturn(rows(List.of(new FmEmployee())));
            var versions = mock(IFmFormVersionService.class);
            var version = new FmFormVersion();
            version.setSchemaContent("""
                    {"components":[{"type":"number","key":"amount","input":true}]}
                    """);
            when(versions.selectListByParams(anyMap())).thenReturn(rows(List.of(version)));
            var rules = mock(IFmTaskFormRuleService.class);
            var rule = new FmTaskFormRule();
            rule.setTaskDefKey("correction");
            rule.setFormId("form");
            rule.setFormVersionNo(1);
            rule.setFieldPolicy("""
                    {"default":"READ","fields":{"amount":"EDIT"}}
                    """);
            when(rules.findByVersion("tenant", "P", 1)).thenReturn(List.of(rule));
            var snapshots = mock(IFmTaskAssignmentSnapshotService.class);
            when(snapshots.selectListByParams(anyMap(), eq("RESOLVED_DATE"), eq("DESC")))
                    .thenReturn(rows(List.of(new FmTaskAssignmentSnapshot())));
            var guard = mock(FmTenantStatusGuard.class);
            var notices = mock(FmNotificationPublisher.class);
            var groovy = mock(IFmGroovyCancellationLogicService.class);
            var mapper = new ObjectMapper();
            var logic = new FmTaskRuntimeLogicServiceImpl(tasks, runtime, engine.getRepositoryService(),
                    members, guard, null, processes, null, forms, null, employees, null, versions, rules,
                    policies, null, null, null, snapshots, null, audit, null, mock(FmAttachmentBindingService.class),
                    new FmFormSubmissionValidator(mapper), new FmTaskFieldPolicyValidator(mapper),
                    mock(FmTaskActionHookExecutor.class), notices, mapper, groovy);
            var tracking = new FmRequestTrackingLogicServiceImpl(tasks, runtime,
                    engine.getHistoryService(), members, guard, processes, null, null, forms,
                    null, null, null, null, null, audit, notices, mock(FmParallelAddSignLifecycleService.class),
                    null, null, groovy, mock(FmAssignmentIncidentRecorder.class));
            for (String scenario : List.of("WITHDRAW", "CANCEL", "RESUBMIT")) {
                assertTrue(evaluator.isAuthorized("starter", "me", "P", List.of(grant), new Date(199)));
                var vars = FmManagerChangeEngineTest.startVariables();
                vars.put("flowmintStarterAccount", "starter");
                String id = runtime.startProcessInstanceByKey("change", vars).getId();
                var process = new FmProcessInstance();
                process.setTenantId("tenant");
                process.setInitiatorAccount("starter");
                process.setProcessInstanceId(id);
                process.setProcessDefId("P");
                process.setProcessVersionNo(1);
                process.setFormDataId("F1");
                process.setInstanceStatus("RUNNING");
                var form = new FmFormData();
                form.setFormDataId("F1");
                form.setOwnerAccount("me");
                form.setBusinessKey("QA-T15-" + scenario);
                form.setRevisionNo(1);
                form.setDataStatus("RETURNED");
                form.setDataContent("{\"amount\":100}");
                when(processes.selectListByParams(anyMap())).thenReturn(rows(List.of(process)));
                when(forms.selectListByParams(anyMap())).thenReturn(rows(List.of(form)));
                var review = tasks.createTaskQuery().processInstanceId(id).singleResult();
                FmCorrectionTransition.move(runtime, engine.getRepositoryService(), tasks,
                        review, "correction", task -> false);
                assertFalse(evaluator.isAuthorized("starter", "me", "P", List.of(grant), new Date(200)));
                assertFalse(evaluator.isAuthorized("starter", "me", "P", List.of(grant), new Date(201)));
                var correction = tasks.createTaskQuery().processInstanceId(id).singleResult();
                assertEquals("me", correction.getAssignee());
                var request = new FmTaskActionRequest(correction.getId(), "RESUBMIT",
                        "edited", null, null, 1, Map.of("amount", 120), null);
                for (String account : List.of("starter", "other")) {
                    when(user.getUsername()).thenReturn(account);
                    assertThrows(ServiceException.class, () -> logic.action("tenant", request));
                    assertThrows(ServiceException.class, () -> tracking.withdraw("tenant", id, "QA"));
                }
                for (String account : List.of("other", "me")) {
                    when(user.getUsername()).thenReturn(account);
                    assertThrows(ServiceException.class, () -> tracking.cancel("tenant", id, "QA"));
                }
                assertEquals(1, form.getRevisionNo());
                assertEquals("RETURNED", form.getDataStatus());
                if ("RESUBMIT".equals(scenario)) {
                    assertEquals("RUNNING", logic.action("tenant", request).getValue().instanceStatus());
                    assertEquals(2, form.getRevisionNo());
                    assertEquals("SUBMITTED", form.getDataStatus());
                    assertEquals(120, mapper.readTree(form.getDataContent()).path("amount").asInt());
                    verify(audit).recordTaskAction(eq("tenant"), eq(id), eq(correction.getId()),
                            eq("correction"), eq("RESUBMIT"), eq("RESUBMITTED"), eq("me"), eq("me"),
                            eq("edited"), isNull(), same(form), any(), any());
                    assertEquals("boss", tasks.createTaskQuery().processInstanceId(id).singleResult().getAssignee());
                }
                boolean withdraw = "WITHDRAW".equals(scenario);
                String actor = withdraw ? "me" : "starter";
                when(user.getUsername()).thenReturn(actor);
                when(processes.updateStatus(eq("tenant"), eq(id), eq("RUNNING"), eq("CANCELLED"),
                        any(), eq(actor))).thenReturn(true);
                var result = withdraw ? tracking.withdraw("tenant", id, "QA") : tracking.cancel("tenant", id, "QA");
                assertEquals("CANCELLED", result.getValue().instanceStatus());
                assertEquals("CANCELLED", form.getDataStatus());
                assertEquals(0, tasks.createTaskQuery().processInstanceId(id).count());
                assertEquals(0, runtime.createProcessInstanceQuery().processInstanceId(id).count());
                verify(audit).recordTaskAction(eq("tenant"), eq(id), isNull(), isNull(),
                        eq(withdraw ? "WITHDRAW" : "CANCEL"), eq("CANCELLED"), eq(actor), eq("me"),
                        isNull(), eq("QA"), same(form), isNull(), any());
            }
        } finally {
            engine.close();
        }
    }
}

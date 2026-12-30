package org.qifu.fm.domain.resolver;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.qifu.fm.mapper.FmProcessInstanceMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.entity.TbAccount;
import org.qifu.core.model.User;
import org.qifu.core.service.IAccountService;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.domain.notification.FmNotificationPublisher;
import org.qifu.fm.domain.runtime.FmTaskActionHookExecutor;
import org.qifu.fm.domain.tenant.FmTenantStatusGuard;
import org.qifu.fm.dto.command.FmTaskActionRequest;
import org.qifu.fm.entity.*;
import org.qifu.fm.flowable.FmLeaveAssignment;
import org.qifu.fm.logic.impl.FmRuntimeAuditLogicServiceImpl;
import org.qifu.fm.logic.impl.FmTaskRuntimeLogicServiceImpl;
import org.qifu.fm.service.*;

import tools.jackson.databind.ObjectMapper;

class FmLeaveExpiryEngineTest {
    private static <T> DefaultResult<T> result(T value) {
        var result = new DefaultResult<T>();
        result.setValue(value);
        return result;
    }

    @Test
    void expirationKeepsExistingProxyButNextApprovalReturnsToPrincipal() throws Exception {
        runApprovals(true);
    }

    @Test
    void completedProxyApprovalsStayWithActorAfterGrantExpires() throws Exception {
        runApprovals(false);
    }

    @SuppressWarnings("unchecked")
    private void runApprovals(boolean expireBeforeApproval) throws Exception {
        var resolver = FmManagerSourceResolverTest.managerResolver(Map.of("own", "boss"), Map.of());
        var grants = mock(IFmWorkflowDelegationService.class);
        var grant = new FmWorkflowDelegation();
        grant.setTenantId("tenant");
        grant.setStatus("ACTIVE");
        grant.setDelegationId("leave-1");
        grant.setScopeType("LEAVE_PROCESS");
        grant.setScopeRefId("P");
        grant.setPrincipalAccount("boss");
        grant.setDelegateAccount("proxy");
        grant.setProhibitSelfApproval("Y");
        grant.setEffectiveFrom(new Date(0));
        grant.setEffectiveTo(new Date(Long.MAX_VALUE));
        when(grants.selectListByParams(anyMap())).thenReturn(result(List.of(grant)));
        IAccountService<TbAccount, String> accounts = mock(IAccountService.class);
        var proxy = new TbAccount();
        proxy.setAccount("proxy");
        proxy.setOnJob("Y");
        when(accounts.selectByUniqueKey(any())).thenReturn(result(proxy));
        var leave = new FmLeaveAssignment(grants, resolver, accounts);

        var forms = mock(IFmFormDataService.class);
        var form = new FmFormData();
        form.setFormDataId("F1");
        form.setBusinessKey("QA-T14");
        form.setOwnerAccount("me");
        form.setDataContent("{}");
        form.setRevisionNo(1);
        form.setFormVersionNo(1);
        when(forms.lockByFormDataId("tenant", "F1")).thenReturn("oid");
        when(forms.selectListByParams(anyMap())).thenReturn(result(List.of(form)));
        var snapshots = mock(IFmTaskAssignmentSnapshotService.class);
        var saved = new ArrayList<FmTaskAssignmentSnapshot>();
        doAnswer(call -> {
            saved.add(call.getArgument(0));
            return null;
        }).when(snapshots).insert(any(FmTaskAssignmentSnapshot.class));
        when(snapshots.selectListByParams(anyMap(), eq("RESOLVED_DATE"), eq("DESC"))).thenAnswer(call -> {
            Map<?, ?> params = call.getArgument(0);
            return result(saved.stream().filter(s -> s.getTaskId().equals(params.get("taskId"))).toList());
        });
        var details = mock(IFmTaskAssignmentSnapshotDtlService.class);
        var actions = mock(IFmTaskActionService.class);
        var assignments = mock(IFmEmployeeOrgAssignmentService.class);
        when(assignments.selectListByParams(anyMap())).thenReturn(result(List.of()));
        var formSnapshots = mock(IFmFormSnapshotService.class);
        var audit = new FmRuntimeAuditLogicServiceImpl(forms, formSnapshots, actions, snapshots,
                details, assignments, null, null, null);
        var policies = mock(IFmTaskPolicyService.class);
        var engine = FmManagerChangeEngineTest.engine(resolver, leave, audit, policies);
        try {
            var runtime = engine.getRuntimeService();
            var tasks = engine.getTaskService();
            var instance = runtime.startProcessInstanceByKey("change", FmManagerChangeEngineTest.startVariables());
            var process = new FmProcessInstance();
            process.setTenantId("tenant");
            process.setInitiatorAccount("me");
            process.setProcessInstanceId(instance.getId());
            process.setProcessDefId("P");
            process.setProcessVersionNo(1);
            process.setFormDataId("F1");
            process.setInstanceStatus("RUNNING");
            var processes = mock(IFmProcessInstanceService.class);
            when(processes.selectListByParams(anyMap())).thenReturn(result(List.of(process)));
            when(processes.updateStatus(eq("tenant"), eq(instance.getId()), eq("RUNNING"),
                    eq("COMPLETED"), any(), eq(expireBeforeApproval ? "boss" : "proxy"))).thenReturn(true);
            var members = mock(IFmTenantAccountService.class);
            when(members.selectListByParams(anyMap())).thenReturn(result(List.of(new FmTenantAccount())));
            var employees = mock(IFmEmployeeService.class);
            when(employees.selectListByParams(anyMap())).thenReturn(result(List.of(new FmEmployee())));
            var versions = mock(IFmFormVersionService.class);
            when(versions.selectListByParams(anyMap())).thenReturn(result(List.of(new FmFormVersion())));
            var rules = mock(IFmTaskFormRuleService.class);
            when(rules.findByVersion("tenant", "P", 1)).thenReturn(List.of("first", "second").stream()
                    .map(key -> {
                        var rule = new FmTaskFormRule();
                        rule.setTaskDefKey(key);
                        rule.setFormId("form");
                        rule.setFormVersionNo(1);
                        return rule;
                    }).toList());
            var logic = new FmTaskRuntimeLogicServiceImpl(tasks, runtime, engine.getRepositoryService(),
                    members, mock(FmTenantStatusGuard.class), grants, processes, null, forms,
                    formSnapshots, employees, null, versions, rules, policies, null, null,
                    actions, snapshots, null, audit, null, null, null, null,
                    mock(FmTaskActionHookExecutor.class), mock(FmNotificationPublisher.class),
                    new ObjectMapper(), null);
            var first = tasks.createTaskQuery().processInstanceId(instance.getId()).singleResult();
            assertEquals("proxy", first.getAssignee());
            // Move the effective end into the past without changing status or deleting the grant.
            if (expireBeforeApproval) grant.setEffectiveTo(new Date(System.currentTimeMillis() - 1));
            var user = mock(User.class);
            try (var users = mockStatic(UserUtils.class)) {
                users.when(UserUtils::getCurrentUser).thenReturn(user);
                for (String key : List.of("first", "second")) {
                    boolean existing = key.equals("first");
                    var task = tasks.createTaskQuery().processInstanceId(instance.getId()).singleResult();
                    assertEquals(key, task.getTaskDefinitionKey());
                    if (existing) assertEquals(first.getId(), task.getId());
                    String actor = existing || !expireBeforeApproval ? "proxy" : "boss";
                    assertEquals(actor, task.getAssignee());
                    var request = new FmTaskActionRequest(task.getId(), "APPROVE", "QA", null, null, 1, null, null);
                    when(user.getUsername()).thenReturn(actor.equals("proxy") ? "boss" : "proxy");
                    var denied = assertThrows(ServiceException.class, () -> logic.action("tenant", request));
                    assertTrue(denied.getMessage().contains("無權處理"));
                    when(user.getUsername()).thenReturn(actor);
                    assertEquals(existing ? "RUNNING" : "COMPLETED",
                            logic.action("tenant", request).getValue().instanceStatus());
                }
            }
            assertEquals(0, runtime.createProcessInstanceQuery().processInstanceId(instance.getId()).count());
            assertEquals(2, saved.size());
            assertTrue(saved.getFirst().getResolutionContext().contains("leave-1"));
            assertEquals(!expireBeforeApproval, saved.getLast().getResolutionContext().contains("leave-1"));
            var detail = ArgumentCaptor.forClass(FmTaskAssignmentSnapshotDtl.class);
            var action = ArgumentCaptor.forClass(FmTaskAction.class);
            verify(details, times(2)).insert(detail.capture());
            verify(actions, times(2)).insert(action.capture());
            for (int i = 0; i < 2; i++) {
                var row = detail.getAllValues().get(i);
                var signed = action.getAllValues().get(i);
                assertEquals("boss", row.getPrincipalAccount());
                assertEquals(i == 0 || !expireBeforeApproval ? "proxy" : "boss", row.getResultAccount());
                assertEquals(row.getResultAccount(), signed.getActorAccount());
                assertEquals("me", signed.getPrincipalAccount());
                assertEquals(saved.get(i).getTaskId(), signed.getTaskId());
                assertEquals(saved.get(i).getAssignmentSnapshotId(), signed.getAssignmentSnapshotId());
                assertEquals(row.getAssignmentSnapshotId(), signed.getAssignmentSnapshotId());
            }
            checkHistory(instance.getId(), action.getAllValues(), grant, expireBeforeApproval);
        } finally {
            engine.close();
        }
    }

    private void checkHistory(String id, List<FmTaskAction> actions, FmWorkflowDelegation grant,
            boolean bossSigned) throws Exception {
        try (var source = new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MariaDB", true)) {
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("""
                    CREATE TABLE fm_process_instance (TENANT_ID VARCHAR, PROCESS_INSTANCE_ID VARCHAR,
                        PROCESS_DEF_ID VARCHAR, PROCESS_VERSION_NO INT, FORM_DATA_ID VARCHAR,
                        INITIATOR_ACCOUNT VARCHAR, BUSINESS_KEY VARCHAR, DOCUMENT_NUMBER VARCHAR,
                        INSTANCE_STATUS VARCHAR, START_DATE TIMESTAMP, END_DATE TIMESTAMP)
                    """);
            jdbc.update("""
                    INSERT INTO fm_process_instance VALUES
                    ('tenant',?,'P',1,'F1','me','business','doc','COMPLETED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                    """, id);
            jdbc.execute("""
                    CREATE TABLE fm_form_data AS SELECT 'tenant' TENANT_ID,'F1' FORM_DATA_ID,
                        'form' FORM_ID,'me' OWNER_ACCOUNT
                    """);
            jdbc.execute("CREATE TABLE fm_process_def AS SELECT 'tenant' TENANT_ID,'P' PROCESS_DEF_ID,'QA' PROCESS_NAME");
            jdbc.execute("CREATE TABLE fm_form_def AS SELECT 'tenant' TENANT_ID,'form' FORM_ID,'QA' FORM_NAME");
            jdbc.execute("""
                    CREATE TABLE fm_task_form_rule (TENANT_ID VARCHAR, PROCESS_DEF_ID VARCHAR,
                        PROCESS_VERSION_NO INT, TASK_DEF_KEY VARCHAR, FIELD_POLICY VARCHAR)
                    """);
            jdbc.execute("""
                    CREATE TABLE fm_task_action (OID VARCHAR, TENANT_ID VARCHAR, PROCESS_INSTANCE_ID VARCHAR,
                        TASK_ID VARCHAR, TASK_DEF_KEY VARCHAR, ACTOR_ACCOUNT VARCHAR, ACTION_TYPE VARCHAR,
                        OUTCOME VARCHAR, ACTION_DATE TIMESTAMP)
                    """);
            for (var action : actions) {
                jdbc.update("INSERT INTO fm_task_action VALUES (?,?,?,?,?,?,?,?,?)", action.getTaskId(),
                        action.getTenantId(), action.getProcessInstanceId(), action.getTaskId(),
                        action.getTaskDefKey(), action.getActorAccount(), action.getActionType(),
                        action.getOutcome(), action.getActionDate());
                jdbc.update("INSERT INTO fm_task_form_rule VALUES ('tenant','P',1,?,?)",
                        action.getTaskDefKey(), action.getTaskDefKey());
            }
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setMapperLocations(new ClassPathResource("org/qifu/core/mapper/DB1Config.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmProcessInstanceMapper.xml"));
            var history = new SqlSessionTemplate(factory.getObject()).getMapper(FmProcessInstanceMapper.class);
            if (!bossSigned) {
                assertTrue(grant.getEffectiveTo().after(new Date()));
                assertHistory(history, id, false);
                grant.setEffectiveTo(new Date(System.currentTimeMillis() - 1));
            }
            assertTrue(grant.getEffectiveTo().before(new Date()));
            assertHistory(history, id, bossSigned);
        }
    }

    private void assertHistory(FmProcessInstanceMapper history, String id, boolean bossSigned) {
        for (String account : List.of("me", "proxy", "boss", "outsider")) {
            boolean owner = account.equals("me");
            boolean signed = account.equals("proxy") || (account.equals("boss") && bossSigned);
            var params = new java.util.HashMap<String, Object>();
            params.put("tenantId", "tenant");
            params.put("account", account);
            params.put("processInstanceId", id);
            params.put("limit", 10);
            params.put("offset", 0);
            var policies = history.signedFieldPolicies(params).stream().sorted().toList();
            assertEquals(!signed ? List.of() : account.equals("boss") ? List.of("second")
                    : bossSigned ? List.of("first") : List.of("first", "second"), policies);
            for (String relation : List.of("ALL", "STARTED", "SIGNED")) {
                params.put("relation", relation);
                boolean visible = switch (relation) {
                    case "STARTED" -> owner;
                    case "SIGNED" -> signed;
                    default -> owner || signed;
                };
                var rows = history.selectUserHistory(params);
                assertEquals(visible ? 1 : 0, rows.size(), account + "/" + relation);
                assertEquals(rows.size(), history.countUserHistory(params));
                if (!visible) continue;
                var row = rows.getFirst();
                assertEquals(id, row.getProcessInstanceId());
                assertEquals(owner, row.getApplicant());
                assertEquals(owner, row.getStarter());
                assertEquals(signed, row.getApprover());
                assertEquals(signed ? "APPROVE" : null, row.getLastActionType());
            }
        }
    }
}

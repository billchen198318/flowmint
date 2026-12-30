package org.qifu.fm.domain.resolver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.flowable.engine.TaskService;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.qifu.base.model.DefaultResult;
import org.qifu.fm.domain.incident.FmAssignmentIncidentRecorder;
import org.qifu.fm.domain.notification.FmNotificationPublisher;
import org.qifu.fm.dto.command.FmAssignmentSnapshotCommand;
import org.qifu.fm.entity.FmApprovalGroup;
import org.qifu.fm.entity.FmEmployee;
import org.qifu.fm.entity.FmTaskAssignmentRule;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.entity.FmTenantAccount;
import org.qifu.fm.flowable.FmLeaveAssignment;
import org.qifu.fm.flowable.FmTaskAssignmentListener;
import org.qifu.fm.logic.IFmRuntimeAuditLogicService;
import org.qifu.fm.mapper.FmApprovalGroupMemberMapper;
import org.qifu.fm.service.IFmApprovalGroupService;
import org.qifu.fm.service.IFmEmployeeService;
import org.qifu.fm.service.IFmTaskActionService;
import org.qifu.fm.service.IFmTaskAssignmentRuleService;
import org.qifu.fm.service.IFmTaskPolicyService;
import org.qifu.fm.service.IFmTenantAccountService;
import org.qifu.fm.service.impl.FmApprovalGroupMemberServiceImpl;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import tools.jackson.databind.ObjectMapper;

class FmApprovalGroupChangeEngineTest {
    private final List<FmAssignmentSnapshotCommand> snapshots = new ArrayList<>();

    @Test
    void onlyTasksCreatedAfterTheMembershipChangeUseTheNewRoster() throws Exception {
        try (var source = new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MariaDB", true)) {
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("""
                    CREATE TABLE fm_approval_group_member (
                        OID VARCHAR, TENANT_ID VARCHAR, APPROVAL_GROUP_MEMBER_ID VARCHAR,
                        APPROVAL_GROUP_ID VARCHAR, EMPLOYEE_ID VARCHAR, PRIORITY INT, STATUS VARCHAR,
                        EFFECTIVE_FROM TIMESTAMP, EFFECTIVE_TO TIMESTAMP, CUSERID VARCHAR,
                        CDATE TIMESTAMP, UUSERID VARCHAR, UDATE TIMESTAMP)
                    """);
            jdbc.update("""
                    INSERT INTO fm_approval_group_member
                        (TENANT_ID, APPROVAL_GROUP_ID, EMPLOYEE_ID, PRIORITY, STATUS, EFFECTIVE_TO)
                    VALUES ('tenant','group','A',1,'ACTIVE',NULL),
                           ('tenant','group','B',2,'ACTIVE',NULL),
                           ('tenant','group','C',3,'INACTIVE',NULL),
                           ('tenant','group','D',4,'ACTIVE',TIMESTAMP '2000-01-01 00:00:00')
                    """);
            var engine = FmManagerChangeEngineTest.engine(listener(source));
            try {
                var tasks = engine.getTaskService();
                var runtime = engine.getRuntimeService();
                var first = runtime.startProcessInstanceByKey("change", FmManagerChangeEngineTest.startVariables());
                var vars = FmManagerChangeEngineTest.startVariables();
                vars.put("flowmintFormDataId", "F2");
                var second = runtime.startProcessInstanceByKey("change", vars);
                String open = tasks.createTaskQuery().processInstanceId(first.getId()).singleResult().getId();
                String claimed = tasks.createTaskQuery().processInstanceId(second.getId()).singleResult().getId();
                visible(tasks, open, "A", "B");
                visible(tasks, claimed, "A", "B");
                tasks.claim(claimed, "A");
                visible(tasks, claimed, "A");

                assertEquals(2, jdbc.update("""
                        UPDATE fm_approval_group_member SET STATUS=CASE EMPLOYEE_ID
                            WHEN 'A' THEN 'INACTIVE' ELSE 'ACTIVE' END
                        WHERE TENANT_ID='tenant' AND APPROVAL_GROUP_ID='group' AND EMPLOYEE_ID IN ('A','C')
                        """));
                visible(tasks, open, "A", "B");
                visible(tasks, claimed, "A");
                assertEquals("A", tasks.createTaskQuery().taskId(claimed).singleResult().getAssignee());
                tasks.complete(claimed);
                var next = tasks.createTaskQuery().processInstanceId(second.getId()).singleResult();
                assertEquals("second", next.getTaskDefinitionKey());
                visible(tasks, next.getId(), "B", "C");
                vars.put("flowmintFormDataId", "F3");
                var third = runtime.startProcessInstanceByKey("change", vars);
                String fresh = tasks.createTaskQuery().processInstanceId(third.getId()).singleResult().getId();
                visible(tasks, fresh, "B", "C");
                visible(tasks, open, "A", "B");
                assertEquals(List.of(open, claimed, next.getId(), fresh),
                        snapshots.stream().map(FmAssignmentSnapshotCommand::taskId).toList());
                assertEquals(List.of(List.of("A", "B"), List.of("A", "B"), List.of("B", "C"), List.of("B", "C")),
                        snapshots.stream().map(s -> s.candidates().stream().map(c -> c.account()).toList()).toList());
            } finally {
                engine.close();
            }
        }
    }

    private void visible(TaskService tasks, String id, String... accounts) {
        var actual = List.of("A", "B", "C", "D").stream()
                .filter(account -> tasks.createTaskQuery().taskId(id).taskCandidateOrAssigned(account)
                        .singleResult() != null).toList();
        assertEquals(List.of(accounts), actual);
    }

    private FmTaskAssignmentListener listener(SingleConnectionDataSource source) throws Exception {
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setMapperLocations(new ClassPathResource("org/qifu/core/mapper/DB1Config.xml"),
                new ClassPathResource("org/qifu/fm/mapper/FmApprovalGroupMemberMapper.xml"));
        var members = new FmApprovalGroupMemberServiceImpl(
                new SqlSessionTemplate(factory.getObject()).getMapper(FmApprovalGroupMemberMapper.class));
        var groups = mock(IFmApprovalGroupService.class);
        when(groups.selectListByParams(anyMap())).thenReturn(result(new FmApprovalGroup()));
        var employees = mock(IFmEmployeeService.class);
        when(employees.selectListByParams(anyMap())).thenAnswer(call -> {
            Map<String, Object> params = call.getArgument(0);
            String account = (String) params.getOrDefault("employeeId", params.get("account"));
            var employee = new FmEmployee();
            employee.setEmployeeId(account);
            employee.setAccount(account);
            employee.setDisplayName(account);
            return result(employee);
        });
        var accounts = mock(IFmTenantAccountService.class);
        when(accounts.selectListByParams(anyMap())).thenReturn(result(new FmTenantAccount()));
        var mapper = new ObjectMapper();
        var resolver = new FmAssignmentResolverService(employees, null, null, null, groups, members,
                null, null, null, null, null, null, null, accounts, mapper);
        var policies = mock(IFmTaskPolicyService.class);
        var rules = mock(IFmTaskAssignmentRuleService.class);
        var policyList = new ArrayList<FmTaskPolicy>();
        var ruleList = new ArrayList<FmTaskAssignmentRule>();
        for (String key : List.of("first", "second")) {
            var policy = new FmTaskPolicy();
            policy.setTaskDefKey(key);
            policy.setAssignmentMode("CANDIDATE");
            policy.setSelfApprovalPolicy("ALLOW");
            policy.setDuplicatePolicy("KEEP_EACH_LEVEL");
            policyList.add(policy);
            var rule = new FmTaskAssignmentRule();
            rule.setTenantId("tenant");
            rule.setTaskDefKey(key);
            rule.setStatus("ACTIVE");
            rule.setResolverType("APPROVAL_GROUP");
            rule.setResolverConfig("""
                    {"approvalGroupId":"group"}
                    """);
            rule.setRuleSeq(1);
            rule.setMaxResults(10);
            ruleList.add(rule);
        }
        when(policies.findByVersion("tenant", "P", 1)).thenReturn(policyList);
        when(rules.findByVersion("tenant", "P", 1)).thenReturn(ruleList);
        var audit = mock(IFmRuntimeAuditLogicService.class);
        when(audit.recordAssignmentSnapshot(any(), any())).thenAnswer(call -> {
            snapshots.add(call.getArgument(0));
            return "snapshot-" + snapshots.size();
        });
        var incidents = mock(FmAssignmentIncidentRecorder.class);
        when(incidents.record(any())).thenAnswer(call -> {
            throw new AssertionError("Unexpected assignment incident: " + call.getArgument(0));
        });
        return new FmTaskAssignmentListener(rules, policies, resolver, audit,
                incidents, mock(FmNotificationPublisher.class),
                mock(IFmTaskActionService.class), mock(FmLeaveAssignment.class), mapper);
    }

    private static <T> DefaultResult<List<T>> result(T value) {
        var result = new DefaultResult<List<T>>();
        result.setValue(List.of(value));
        return result;
    }
}

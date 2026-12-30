package org.qifu.fm.domain.resolver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.qifu.base.model.DefaultResult;
import org.qifu.fm.dto.view.FmResolverPreviewView;
import org.qifu.fm.entity.FmEmployee;
import org.qifu.fm.entity.FmEmployeeDuty;
import org.qifu.fm.entity.FmOrgDuty;
import org.qifu.fm.entity.FmEmployeeOrgAssignment;
import org.qifu.fm.entity.FmOrgUnitHead;
import org.qifu.fm.entity.FmOrgUnitVersion;
import org.qifu.fm.entity.FmTaskAssignmentRule;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.entity.FmTenantAccount;
import org.qifu.fm.service.IFmEmployeeOrgAssignmentService;
import org.qifu.fm.service.IFmEmployeeService;
import org.qifu.fm.service.IFmEmployeeDutyService;
import org.qifu.fm.service.IFmOrgDutyService;
import org.qifu.fm.service.IFmOrgUnitHeadService;
import org.qifu.fm.service.IFmOrgUnitVersionService;
import org.qifu.fm.service.IFmTenantAccountService;

import tools.jackson.databind.ObjectMapper;

class FmManagerSourceResolverTest {

    @Test
    void orgDutyResolvesOnlyDistinctEmployeesInInitiatorsUnit() throws Exception {
        var employees = mock(IFmEmployeeService.class);
        var assignments = mock(IFmEmployeeOrgAssignmentService.class);
        var members = mock(IFmEmployeeDutyService.class);
        var duties = mock(IFmOrgDutyService.class);
        var memberships = mock(IFmTenantAccountService.class);
        var resolver = new FmAssignmentResolverService(
                employees, assignments, null, null, null, null, null, null,
                members, duties, null, null, null, memberships, new ObjectMapper());
        when(employees.selectListByParams(anyMap())).thenAnswer(call -> {
            Map<String, Object> params = call.getArgument(0);
            String id = (String) params.getOrDefault("employeeId", params.get("account"));
            var employee = new FmEmployee();
            employee.setEmployeeId(id);
            employee.setAccount(id);
            return result(List.of(employee));
        });
        when(memberships.selectListByParams(anyMap())).thenReturn(result(List.of(new FmTenantAccount())));
        when(assignments.selectListByParams(anyMap())).thenAnswer(call -> {
            Map<String, Object> params = call.getArgument(0);
            String id = (String) params.getOrDefault("employeeOrgAssignmentId", "me");
            return result(List.of(assignment(id, "outside".equals(id) ? "other" : "own", id)));
        });
        when(duties.selectListByParams(anyMap())).thenAnswer(call -> {
            Map<?, ?> params = call.getArgument(0);
            assertEquals("own", params.get("orgUnitId"));
            assertEquals("qa-duty", params.get("dutyId"));
            return result(List.of(new FmOrgDuty()));
        });
        var outside = new FmEmployeeDuty();
        outside.setEmployeeOrgAssignmentId("outside");
        var inside = new FmEmployeeDuty();
        inside.setEmployeeOrgAssignmentId("reviewer");
        when(members.selectListByParams(anyMap(), anyString(), anyString()))
                .thenReturn(result(List.of(outside, inside, inside)));
        var rule = new FmTaskAssignmentRule();
        rule.setTenantId("tenant");
        rule.setTaskDefKey("review");
        rule.setResolverType("ORG_DUTY");
        rule.setResolverConfig("{\"dutyId\":\"qa-duty\"}");
        rule.setMaxResults(10);
        rule.setRuleSeq(1);
        var preview = resolver.resolve(rule, "me", Map.of());
        assertEquals(List.of("reviewer"), preview.candidates().stream().map(c -> c.account()).toList());
    }

    @Test
    void explicitManagerCannotBeAnotherAssignmentOfSameEmployee() throws Exception {
        var assignments = mock(IFmEmployeeOrgAssignmentService.class);
        var resolver = new FmAssignmentResolverService(null, assignments, null, null, null,
                null, null, null, null, null, null, null, null, null, new ObjectMapper());
        var applicant = assignment("a", "own", "same");
        applicant.setManagerSource("EXPLICIT");
        applicant.setDirectManagerAssignmentId("b");
        when(assignments.selectListByParams(anyMap()))
                .thenReturn(result(List.of(assignment("b", "parent", "same"))));
        assertNull(resolver.managerAssignment("tenant", applicant));
    }

    @Test
    void resolvesOwnAndParentFormalHeadsThroughActiveAssignments() throws Exception {
        IFmEmployeeService employees = mock(IFmEmployeeService.class);
        IFmEmployeeOrgAssignmentService assignments = mock(IFmEmployeeOrgAssignmentService.class);
        IFmOrgUnitHeadService heads = mock(IFmOrgUnitHeadService.class);
        IFmOrgUnitVersionService units = mock(IFmOrgUnitVersionService.class);
        IFmTenantAccountService memberships = mock(IFmTenantAccountService.class);
        FmAssignmentResolverService resolver = new FmAssignmentResolverService(
                employees, assignments, heads, units, null, null, null, null,
                null, null, null, null, null, memberships, new ObjectMapper());
        FmEmployeeOrgAssignment ownManager = assignment("own-manager", "own", "e1");
        FmEmployeeOrgAssignment parentManager = assignment("parent-manager", "parent", "e2");
        when(assignments.selectListByParams(anyMap(), anyString(), anyString()))
                .thenAnswer(call -> {
                    Map<?, ?> params = call.getArgument(0);
                    return result("e1".equals(params.get("employeeId"))
                            ? List.of(ownManager) : List.of(parentManager));
                });
        when(heads.selectListByParams(anyMap(), anyString(), anyString()))
                .thenAnswer(call -> {
                    Map<?, ?> params = call.getArgument(0);
                    String unit = (String) params.get("orgUnitId");
                    FmOrgUnitHead head = new FmOrgUnitHead();
                    head.setHeadType("HEAD");
                    head.setEmployeeId("own".equals(unit) ? "e1" : "e2");
                    return result(List.of(head));
                });
        when(employees.selectListByParams(anyMap())).thenAnswer(call -> {
            Map<?, ?> params = call.getArgument(0);
            FmEmployee employee = new FmEmployee();
            employee.setEmployeeId((String) params.get("employeeId"));
            employee.setAccount("manager");
            return result(List.of(employee));
        });
        when(memberships.selectListByParams(anyMap()))
                .thenReturn(result(List.of(new FmTenantAccount())));
        FmOrgUnitVersion ownUnit = new FmOrgUnitVersion();
        ownUnit.setParentOrgUnitId("parent");
        when(units.selectListByParams(anyMap(), anyString(), anyString()))
                .thenReturn(result(List.of(ownUnit)));

        FmEmployeeOrgAssignment applicant = assignment("applicant", "own", "e0");
        applicant.setManagerSource("ORG_HEAD");
        assertEquals("own-manager", resolver.managerAssignment("tenant", applicant)
                .getEmployeeOrgAssignmentId());
        applicant.setManagerSource("PARENT_HEAD");
        assertEquals("parent-manager", resolver.managerAssignment("tenant", applicant)
                .getEmployeeOrgAssignmentId());
        applicant.setEmployeeId("e2");
        assertNull(resolver.managerAssignment("tenant", applicant));
        applicant.setManagerSource("NONE");
        assertNull(resolver.managerAssignment("tenant", applicant));
    }

    @Test
    void skipSelfStopsAtFirstOtherHead() throws Exception {
        assertEquals("boss", head(Map.of("own", "boss"), Map.of(), "SKIP_TO_NEXT", "ASSIGNEE")
                .candidates().getFirst().account());
        assertEquals("boss", head(Map.of("own", "me", "parent", "boss"),
                Map.of("own", "parent"), "SKIP_TO_NEXT", "ASSIGNEE").candidates().getFirst().account());
    }

    @Test
    void skipsRepeatedSelfAndVacantAncestor() throws Exception {
        assertEquals("boss", head(Map.of("own", "me", "parent", "me", "root", "boss"),
                Map.of("own", "parent", "parent", "vacant", "vacant", "root"),
                "SKIP_TO_NEXT", "ASSIGNEE").candidates().getFirst().account());
    }

    @Test
    void noEligibleHeadDoesNotResolveToInitiator() throws Exception {
        assertEquals("NOT_FOUND", head(Map.of("own", "me"), Map.of(),
                "SKIP_TO_NEXT", "ASSIGNEE").resultStatus());
        assertEquals("NOT_FOUND", head(Map.of("parent", "boss"), Map.of("own", "parent"),
                "SKIP_TO_NEXT", "ASSIGNEE").resultStatus());
        assertEquals("ERROR", head(Map.of("own", "me"), Map.of("own", "parent", "parent", "own"),
                "SKIP_TO_NEXT", "ASSIGNEE").resultStatus());
    }

    @Test
    void leavesOtherPoliciesAndMultiInstanceResolutionAlone() throws Exception {
        var heads = Map.of("own", "me", "parent", "boss");
        var parents = Map.of("own", "parent");
        for (String policy : List.of("ALLOW", "INCIDENT", "REQUIRE_ALTERNATE")) {
            assertEquals("me", head(heads, parents, policy, "ASSIGNEE").candidates().getFirst().account());
        }
        assertEquals("me", head(heads, parents, "SKIP_TO_NEXT", "ALL").candidates().getFirst().account());
    }

    @Test
    void fallbackCannotReintroduceTheApplicant() throws Exception {
        var heads = Map.of("own", "me");
        assertEquals("NOT_FOUND", head(heads, Map.of(), "SKIP_TO_NEXT", "ASSIGNEE", "me").resultStatus());
        var resolved = head(heads, Map.of(), "SKIP_TO_NEXT", "ASSIGNEE", "me", "alternate");
        assertEquals(1, resolved.candidates().size());
        assertEquals("alternate", resolved.candidates().getFirst().account());
    }

    static FmAssignmentResolverService managerResolver(Map<String, String> managers,
            Map<String, String> parents) throws Exception {
        return managerResolver(managers, parents, () -> assignment("a", "own", "me"));
    }

    static FmAssignmentResolverService managerResolver(Map<String, String> managers,
            Map<String, String> parents, java.util.function.Supplier<FmEmployeeOrgAssignment> primary)
            throws Exception {
        var employees = mock(IFmEmployeeService.class);
        var assignments = mock(IFmEmployeeOrgAssignmentService.class);
        var heads = mock(IFmOrgUnitHeadService.class);
        var units = mock(IFmOrgUnitVersionService.class);
        var memberships = mock(IFmTenantAccountService.class);
        var resolver = new FmAssignmentResolverService(
                employees, assignments, heads, units, null, null, null, null,
                null, null, null, null, null, memberships, new ObjectMapper());
        when(employees.selectListByParams(anyMap())).thenAnswer(call -> {
            Map<String, Object> params = call.getArgument(0);
            String id = (String) params.getOrDefault("employeeId", params.get("account"));
            var employee = new FmEmployee();
            employee.setEmployeeId(id);
            employee.setAccount(id);
            return result(List.of(employee));
        });
        when(memberships.selectListByParams(anyMap())).thenReturn(result(List.of(new FmTenantAccount())));
        when(assignments.selectListByParams(anyMap())).thenAnswer(call -> result(List.of(primary.get())));
        when(assignments.selectListByParams(anyMap(), anyString(), anyString())).thenAnswer(call -> {
            Map<?, ?> params = call.getArgument(0);
            return result(List.of(assignment("b", (String) params.get("orgUnitId"),
                    (String) params.get("employeeId"))));
        });
        when(heads.selectListByParams(anyMap(), anyString(), anyString())).thenAnswer(call -> {
            Map<?, ?> params = call.getArgument(0);
            String employee = managers.get(params.get("orgUnitId"));
            if (employee == null) return result(List.of());
            var head = new FmOrgUnitHead();
            head.setHeadType("HEAD");
            head.setEmployeeId(employee);
            return result(List.of(head));
        });
        when(units.selectListByParams(anyMap(), anyString(), anyString())).thenAnswer(call -> {
            Map<?, ?> params = call.getArgument(0);
            var unit = new FmOrgUnitVersion();
            unit.setParentOrgUnitId(parents.get(params.get("orgUnitId")));
            return result(List.of(unit));
        });
        return resolver;
    }

    private FmResolverPreviewView head(Map<String, String> managers, Map<String, String> parents,
            String selfPolicy, String mode, String... fallbackAccounts) throws Exception {
        var resolver = managerResolver(managers, parents);
        var rule = new FmTaskAssignmentRule();
        rule.setTenantId("tenant");
        rule.setResolverType("INITIATOR_ORG_HEAD");
        rule.setMaxResults(10);
        if (fallbackAccounts.length > 0) {
            rule.setFallbackConfig(new ObjectMapper().writeValueAsString(Map.of(
                    "resolverType", "FIXED_ACCOUNT",
                    "resolverConfig", Map.of("accounts", fallbackAccounts))));
        }
        rule.setRuleSeq(1);
        var policy = new FmTaskPolicy();
        policy.setAssignmentMode(mode);
        policy.setSelfApprovalPolicy(selfPolicy);
        return resolver.resolve(rule, "me", Map.of(), policy);
    }

    static FmEmployeeOrgAssignment assignment(String id, String unit, String employeeId) {
        FmEmployeeOrgAssignment value = new FmEmployeeOrgAssignment();
        value.setEmployeeOrgAssignmentId(id);
        value.setOrgUnitId(unit);
        value.setEmployeeId(employeeId);
        return value;
    }

    private static <T> DefaultResult<T> result(T value) {
        DefaultResult<T> result = new DefaultResult<>();
        result.setValue(value);
        return result;
    }
}

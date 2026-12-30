package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.flowable.engine.delegate.DelegateExecution;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.fm.domain.authority.FmApprovalAuthorityConditionEvaluator;
import org.qifu.fm.domain.resolver.FmAssignmentResolverService;
import org.qifu.fm.dto.command.FmProcessSubmitCommand;
import org.qifu.fm.entity.*;
import org.qifu.fm.flowable.FmTaskAssignmentListener;
import org.qifu.fm.service.*;
import org.springframework.test.util.ReflectionTestUtils;

import tools.jackson.databind.ObjectMapper;

class FmCrossDepartmentProxyTest {
    private final ObjectMapper json = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(ints = {49999, 50000, 52500})
    void sameOperatorUsesApplicantsDepartmentAndAmountChain(int amount) throws Exception {
        var resolver = resolver();
        var rules = mock(IFmTaskAssignmentRuleService.class);
        var policies = mock(IFmTaskPolicyService.class);
        var department = rule("departmentApproval", "INITIATOR_ORG_HEAD");
        var approval = rule("amountApproval", "APPROVAL_AUTHORITY");
        approval.setResolverConfig(json.writeValueAsString(Map.of("approvalAuthorityId", "limit")));
        when(rules.findByVersion("T", "PR", 1)).thenReturn(List.of(department, approval));
        var policy = new FmTaskPolicy();
        policy.setTaskDefKey("amountApproval");
        policy.setAssignmentMode("SEQUENTIAL");
        policy.setDuplicatePolicy("SKIP_ALREADY_APPROVED");
        policy.setSelfApprovalPolicy("SKIP_TO_NEXT");
        var history = mock(IFmTaskActionService.class);
        when(policies.findByVersion("T", "PR", 1)).thenReturn(List.of(policy));
        var listener = new FmTaskAssignmentListener(rules, policies, resolver, null, null, null, history, null, json);

        for (String owner : List.of("research", "it")) {
            var command = new FmProcessSubmitCommand("T", "PR", "form", 1, "key", owner,
                    Map.of("totalAmountTwd", amount), null, 1);
            var version = new FmProcessVersion();
            version.setVersionNo(1);
            var form = new FmFormData();
            form.setFormDataId("data");
            var runtime = mock(FmProcessRuntimeLogicServiceImpl.class);
            Map<String, Object> variables = ReflectionTestUtils.invokeMethod(runtime, "runtimeVariables",
                    command, version, assignment(owner), form, "business", "it");
            assertEquals("it", variables.get("flowmintStarterAccount"));
            String source = (String) variables.get(FmTaskAssignmentListener.VARIABLE_INITIATOR_ACCOUNT);
            assertEquals(owner, source);
            assertEquals(owner, variables.get(FmTaskAssignmentListener.VARIABLE_INITIATOR_ORG_UNIT_ID));
            assertEquals(owner + "-manager", resolver.resolve(department, source).candidates().getFirst().account());
            var execution = mock(DelegateExecution.class);
            when(execution.getVariable(anyString())).thenAnswer(call -> variables.get(call.getArgument(0)));
            var expected = amount < 50000 ? List.of(owner + "-manager")
                    : List.of(owner + "-manager", owner + "-director");
            assertEquals(expected, listener.multiInstanceAccounts(execution, "amountApproval"));

            // A01 skips the department manager who already approved this revision.
            var approved = new FmTaskAction();
            approved.setActorAccount(owner + "-manager");
            approved.setActionType("APPROVE");
            approved.setOutcome("APPROVED");
            when(history.selectListByParams(anyMap(), anyString(), anyString())).thenReturn(result(approved));
            when(execution.getProcessInstanceId()).thenReturn("instance-" + owner);
            assertEquals(amount < 50000 ? List.of() : List.of(owner + "-director"),
                    listener.multiInstanceAccounts(execution, "amountApproval"));
        }
    }

    @ParameterizedTest
    @CsvSource({
            "it,49999", "it,50000", "it,52500",
            "research,49999", "research,50000", "research,52500"
    })
    void selectedUnitIsStoredButPrimaryUnitDrivesHeadsDutiesAndLimits(
            String selectedUnit, int amount) throws Exception {
        var assignments = mock(IFmEmployeeOrgAssignmentService.class);
        var resolver = resolver(assignments);
        var runtime = new FmProcessRuntimeLogicServiceImpl(
                null, null, null, null, null, null, assignments, null, mock(IFmFormDataService.class), null,
                null, null, null, null, null, null, null, null, null, null,
                null, null, json, null, null);
        var applicant = new FmEmployee();
        applicant.setAccount("it");
        applicant.setEmployeeId("it");
        Map<String, Object> data = Map.of("applicantAccount", "it", "applicantAssignmentId", "job-" + selectedUnit,
                "applicantOrgId", selectedUnit, "totalAmountTwd", amount);
        FmEmployeeOrgAssignment selected = ReflectionTestUtils.invokeMethod(runtime, "selectedOrPrimaryAssignment",
                "T", applicant, data);
        assertEquals(selectedUnit, selected.getOrgUnitId());
        assertEquals("it".equals(selectedUnit) ? "Y" : "N", selected.getIsPrimary());
        assertEquals("job-" + selectedUnit, selected.getEmployeeOrgAssignmentId());
        var mismatched = new java.util.HashMap<>(data);
        mismatched.put("applicantOrgId", "it".equals(selectedUnit) ? "research" : "it");
        var failure = assertThrows(ServiceException.class,
                () -> ReflectionTestUtils.invokeMethod(runtime, "selectedOrPrimaryAssignment", "T", applicant, mismatched));
        assertEquals("申請部門與所選任職不一致", failure.getMessage());
        var command = new FmProcessSubmitCommand("T", "PR", "form", 1, "key", "it", data, null, 1);
        FmFormData form = ReflectionTestUtils.invokeMethod(runtime, "insertFormData",
                command, selected, "business", "number", new java.util.Date());
        assertEquals(selectedUnit, form.getOwnerOrgUnitId());
        assertEquals("job-" + selectedUnit, json.readTree(form.getDataContent())
                .path("applicantAssignmentId").asString());
        var version = new FmProcessVersion();
        version.setVersionNo(1);
        Map<String, Object> variables = ReflectionTestUtils.invokeMethod(runtime, "runtimeVariables",
                command, version, selected, form, "business", "it");
        assertEquals(selectedUnit, variables.get(FmTaskAssignmentListener.VARIABLE_INITIATOR_ORG_UNIT_ID));
        String source = (String) variables.get(FmTaskAssignmentListener.VARIABLE_INITIATOR_ACCOUNT);
        var input = Map.of("form", variables.get(FmTaskAssignmentListener.VARIABLE_FORM_DATA));
        var department = rule("departmentApproval", "INITIATOR_ORG_HEAD");
        assertEquals("it-manager", resolver.resolve(department, source, input).candidates().getFirst().account());
        var approval = rule("amountApproval", "APPROVAL_AUTHORITY");
        approval.setResolverConfig(json.writeValueAsString(Map.of("approvalAuthorityId", "limit")));
        assertEquals(amount < 50000 ? List.of("it-manager") : List.of("it-manager", "it-director"),
                resolver.resolve(approval, source, input).candidates().stream()
                        .map(candidate -> candidate.account()).toList());

        var duty = rule("unitDuty", "ORG_DUTY");
        duty.setResolverConfig(json.writeValueAsString(Map.of("dutyId", "it-duty")));
        assertEquals(List.of("it-officer"), resolver.resolve(duty, source, input).candidates()
                .stream().map(candidate -> candidate.account()).toList());
        duty.setResolverConfig(json.writeValueAsString(Map.of("dutyId", "research-duty")));
        assertEquals("NOT_FOUND", resolver.resolve(duty, source, input).resultStatus());
        // Control: the same duty is valid for an applicant whose primary unit is research.
        assertEquals("research-officer", resolver.resolve(duty, "research", input)
                .candidates().getFirst().account());
    }

    @Test
    void matchedAuthorityCannotDispatchOnlyTheFirstSuccessfulRule() throws Exception {
        var first = limit("GTE", "manager");
        first.setConditionConfig(json.writeValueAsString(Map.of("conditions",
                List.of(Map.of("field", "form.totalAmountTwd", "operator", "GTE", "value", 0)))));
        first.setRuleSeq(1);
        var second = limit("GTE", "missing");
        second.setRuleSeq(2);
        second.setResolverConfig("{}");
        var resolver = resolver(mock(IFmEmployeeOrgAssignmentService.class), List.of(first, second));
        var approval = rule("amountApproval", "APPROVAL_AUTHORITY");
        approval.setResolverConfig(json.writeValueAsString(Map.of("approvalAuthorityId", "limit")));
        var high = Map.<String, Object>of("form", Map.of("totalAmountTwd", 50000));
        var low = Map.<String, Object>of("form", Map.of("totalAmountTwd", 49999));
        var failure = resolver.resolve(approval, "it", high);
        assertEquals("NOT_FOUND", failure.resultStatus());
        assertEquals(List.of(), failure.candidates());
        assertTrue(failure.message().contains("規則序號 2"));
        assertEquals("it-manager", resolver.resolve(approval, "it", low).candidates().getFirst().account());
        first.setStopAfterApproval("Y");
        assertEquals("it-manager", resolver.resolve(approval, "it", high).candidates().getFirst().account());
        first.setStopAfterApproval("N");
        approval.setFallbackConfig(json.writeValueAsString(Map.of("resolverType", "FIXED_ACCOUNT",
                "resolverConfig", Map.of("accounts", List.of("backup")))));
        assertEquals("backup", resolver.resolve(approval, "it", high).candidates().getFirst().account());
        approval.setFallbackConfig(null);
        second.setTargetRefId("director");
        assertEquals(List.of("it-manager", "it-director"), resolver.resolve(approval, "it", high)
                .candidates().stream().map(candidate -> candidate.account()).toList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ASSIGNEE", "CANDIDATE"})
    void publishChecksNestedAndFallbackLevelModes(String mode) throws Exception {
        var service = mock(FmProcessDefLogicServiceImpl.class);
        var rules = mock(IFmTaskAssignmentRuleService.class);
        var policies = mock(IFmTaskPolicyService.class);
        var limits = mock(IFmApprovalAuthorityRuleService.class);
        ReflectionTestUtils.setField(service, "assignmentRuleService", rules);
        ReflectionTestUtils.setField(service, "taskPolicyService", policies);
        ReflectionTestUtils.setField(service, "approvalAuthorityRuleService", limits);
        var version = new FmProcessVersion();
        version.setTenantId("T");
        version.setProcessDefId("PR");
        version.setVersionNo(1);
        var policy = new FmTaskPolicy();
        policy.setTaskDefKey("amount");
        policy.setAssignmentMode(mode);
        var approval = rule("amount", "APPROVAL_AUTHORITY");
        var config = Map.of("approvalAuthorityId", "limit");
        approval.setResolverConfig(json.writeValueAsString(config));
        var target = limit("GTE", "director");
        when(limits.findByAuthority("T", "limit")).thenReturn(List.of(target));
        when(rules.findByVersion("T", "PR", 1)).thenReturn(List.of(approval));
        when(policies.findByVersion("T", "PR", 1)).thenReturn(List.of(policy));
        Runnable publish = () -> ReflectionTestUtils.invokeMethod(service, "validateLevelMatchModesForPublish", version);
        assertThrows(ServiceException.class, publish::run);
        target.setStatus("INACTIVE");
        publish.run();
        target.setStatus("ACTIVE");
        target.setResolverConfig("{}");
        publish.run();
        approval.setResolverType("TARGET_LEVEL_HEAD");
        approval.setResolverConfig(target.getResolverConfig());
        publish.run();
        target.setResolverConfig(json.writeValueAsString(Map.of("levelMatchMode", "UP_TO_LEVEL")));
        approval.setFallbackConfig(json.writeValueAsString(Map.of("resolverType", "APPROVAL_AUTHORITY",
                "resolverConfig", config)));
        assertThrows(ServiceException.class, publish::run);
        approval.setFallbackConfig(null);
        approval.setResolverConfig(target.getResolverConfig());
        assertThrows(ServiceException.class, publish::run);
        policy.setAssignmentMode("SEQUENTIAL");
        publish.run();
        approval.setResolverType("APPROVAL_AUTHORITY");
        approval.setResolverConfig(json.writeValueAsString(config));
        publish.run();
    }

    private FmAssignmentResolverService resolver() throws Exception {
        return resolver(mock(IFmEmployeeOrgAssignmentService.class));
    }

    private FmAssignmentResolverService resolver(IFmEmployeeOrgAssignmentService assignments) throws Exception {
        return resolver(assignments, List.of(limit("LT", "manager"), limit("GTE", "director")));
    }

    private FmAssignmentResolverService resolver(IFmEmployeeOrgAssignmentService assignments,
            List<FmApprovalAuthorityRule> authorityRules) throws Exception {
        var employees = mock(IFmEmployeeService.class);
        var memberships = mock(IFmTenantAccountService.class);
        var heads = mock(IFmOrgUnitHeadService.class);
        var units = mock(IFmOrgUnitVersionService.class);
        var titles = mock(IFmOrgTitleService.class);
        var levels = mock(IFmOrgApprovalLevelService.class);
        var authorities = mock(IFmApprovalAuthorityService.class);
        var limits = mock(IFmApprovalAuthorityRuleService.class);
        when(employees.selectListByParams(anyMap())).thenAnswer(call -> {
            Map<String, String> params = call.getArgument(0);
            String id = params.getOrDefault("account", params.get("employeeId"));
            var employee = new FmEmployee();
            employee.setAccount(id);
            employee.setEmployeeId(id);
            return result(employee);
        });
        when(memberships.selectListByParams(anyMap())).thenReturn(result(new FmTenantAccount()));
        when(assignments.selectListByParams(anyMap())).thenAnswer(call -> {
            Map<String, String> params = call.getArgument(0);
            String id = params.get("employeeId");
            if (id == null && params.getOrDefault("employeeOrgAssignmentId", "").endsWith("-officer")) {
                return result(assignment(params.get("employeeOrgAssignmentId")));
            }
            var job = assignment(id);
            job.setIsPrimary("Y");
            if ("it".equals(id) && "job-research".equals(params.get("employeeOrgAssignmentId"))) {
                job.setOrgUnitId("research");
                job.setIsPrimary("N");
            }
            job.setEmployeeOrgAssignmentId("job-" + job.getOrgUnitId());
            return result(job);
        });
        when(assignments.selectListByParams(anyMap(), anyString(), anyString())).thenAnswer(call ->
                result(assignment((String) ((Map<?, ?>) call.getArgument(0)).get("employeeId"))));
        when(units.selectListByParams(anyMap(), anyString(), anyString())).thenAnswer(call -> {
            var unit = new FmOrgUnitVersion();
            String id = (String) ((Map<?, ?>) call.getArgument(0)).get("orgUnitId");
            unit.setOrgUnitId(id);
            unit.setUnitType(id.endsWith("-division") ? "COMPANY" : "DEPARTMENT");
            if (!"root".equals(id)) {
                unit.setParentOrgUnitId(id.endsWith("-division") ? "root" : id + "-division");
            }
            return result(unit);
        });
        when(heads.selectListByParams(anyMap(), anyString(), anyString())).thenAnswer(call -> {
            String unit = (String) ((Map<?, ?>) call.getArgument(0)).get("orgUnitId");
            var head = new FmOrgUnitHead();
            head.setHeadType("HEAD");
            head.setEmployeeId(unit.endsWith("-division") ? unit.replace("-division", "-director") : unit + "-manager");
            return result(head);
        });
        when(titles.selectListByParams(anyMap())).thenAnswer(call -> {
            var title = new FmOrgTitle();
            title.setApprovalLevelId((String) ((Map<?, ?>) call.getArgument(0)).get("titleId"));
            return result(title);
        });
        when(levels.selectListByParams(anyMap())).thenAnswer(call -> {
            String level = (String) ((Map<?, ?>) call.getArgument(0)).get("approvalLevelId");
            if ("missing".equals(level)) {
                var empty = new DefaultResult<List<FmOrgApprovalLevel>>();
                empty.setValue(List.of());
                return empty;
            }
            var value = new FmOrgApprovalLevel();
            value.setApprovalLevelId(level);
            value.setLevelName(level);
            value.setLevelOrder("director".equals(level) ? 1 : 2);
            return result(value);
        });
        when(authorities.selectListByParams(anyMap())).thenReturn(result(new FmApprovalAuthority()));
        when(limits.findByAuthority("T", "limit")).thenReturn(authorityRules);
        var duties = mock(IFmOrgDutyService.class);
        var members = mock(IFmEmployeeDutyService.class);
        when(duties.selectListByParams(anyMap())).thenAnswer(call -> {
            Map<String, Object> params = call.getArgument(0);
            assertEquals("T", params.get("tenantId"));
            if ((params.get("orgUnitId") + "-duty").equals(params.get("dutyId"))) {
                return result(new FmOrgDuty());
            }
            var empty = new DefaultResult<List<FmOrgDuty>>();
            empty.setValue(List.of());
            return empty;
        });
        when(members.selectListByParams(anyMap(), anyString(), anyString())).thenAnswer(call -> {
            var member = new FmEmployeeDuty();
            String duty = (String) ((Map<?, ?>) call.getArgument(0)).get("dutyId");
            member.setEmployeeOrgAssignmentId(duty.replace("-duty", "-officer"));
            return result(member);
        });
        return new FmAssignmentResolverService(employees, assignments, heads, units, null, null,
                titles, levels, members, duties, authorities, limits, new FmApprovalAuthorityConditionEvaluator(json),
                memberships, json);
    }

    private FmApprovalAuthorityRule limit(String operator, String level) {
        var rule = new FmApprovalAuthorityRule();
        rule.setStatus("ACTIVE");
        rule.setTargetType("APPROVAL_LEVEL");
        rule.setTargetRefId(level);
        rule.setResolverConfig(json.writeValueAsString(Map.of("levelMatchMode", "UP_TO_LEVEL")));
        rule.setConditionConfig(json.writeValueAsString(Map.of("match", "ALL", "conditions",
                List.of(Map.of("field", "form.totalAmountTwd", "operator", operator, "value", 50000)))));
        return rule;
    }

    private static FmTaskAssignmentRule rule(String key, String type) {
        var rule = new FmTaskAssignmentRule();
        rule.setTaskDefKey(key);
        rule.setTenantId("T");
        rule.setStatus("ACTIVE");
        rule.setResolverType(type);
        rule.setMaxResults(10);
        return rule;
    }

    private static FmEmployeeOrgAssignment assignment(String employee) {
        var value = new FmEmployeeOrgAssignment();
        value.setEmployeeId(employee);
        value.setOrgUnitId(employee.split("-")[0] + (employee.endsWith("-director") ? "-division" : ""));
        value.setManagerSource(employee.endsWith("-manager") ? "PARENT_HEAD" : "ORG_HEAD");
        value.setTitleId(employee.endsWith("-director") ? "director" : "manager");
        return value;
    }

    private static <T> DefaultResult<List<T>> result(T value) {
        var result = new DefaultResult<List<T>>();
        result.setValue(List.of(value));
        return result;
    }
}

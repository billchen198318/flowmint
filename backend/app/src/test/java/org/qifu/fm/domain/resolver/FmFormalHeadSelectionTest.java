package org.qifu.fm.domain.resolver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.qifu.base.model.DefaultResult;
import org.qifu.fm.entity.FmEmployee;
import org.qifu.fm.entity.FmEmployeeOrgAssignment;
import org.qifu.fm.entity.FmOrgUnitHead;
import org.qifu.fm.entity.FmTaskAssignmentRule;
import org.qifu.fm.entity.FmTenantAccount;
import org.qifu.fm.service.IFmEmployeeOrgAssignmentService;
import org.qifu.fm.service.IFmEmployeeService;
import org.qifu.fm.service.IFmOrgUnitHeadService;
import org.qifu.fm.service.IFmTenantAccountService;

import tools.jackson.databind.ObjectMapper;

class FmFormalHeadSelectionTest {
	private final IFmOrgUnitHeadService heads = mock(IFmOrgUnitHeadService.class);
	private final IFmEmployeeOrgAssignmentService assignments = mock(IFmEmployeeOrgAssignmentService.class);
	private final IFmEmployeeService employees = mock(IFmEmployeeService.class);
	private final IFmTenantAccountService memberships = mock(IFmTenantAccountService.class);
	private final FmAssignmentResolverService resolver = new FmAssignmentResolverService(
			employees, assignments, heads, null, null, null, null, null,
			null, null, null, null, null, memberships, new ObjectMapper());
	private final FmTaskAssignmentRule rule = new FmTaskAssignmentRule();
	private final FmEmployeeOrgAssignment formalAssignment = assignment("HEAD");

	@BeforeEach
	void setup() throws Exception {
		rule.setTenantId("tenant");
		rule.setResolverType("INITIATOR_ORG_HEAD");
		when(employees.selectListByParams(anyMap())).thenAnswer(call -> {
			Map<String, Object> query = call.getArgument(0);
			String id = (String) query.getOrDefault("employeeId", "applicant");
			FmEmployee employee = new FmEmployee();
			employee.setEmployeeId(id);
			employee.setAccount(id);
			return rows(employee);
		});
		when(memberships.selectListByParams(anyMap())).thenReturn(rows(new FmTenantAccount()));
		when(assignments.selectListByParams(anyMap())).thenReturn(rows(assignment("applicant")));
		when(assignments.selectListByParams(anyMap(), anyString(), anyString())).thenAnswer(call -> {
			Map<String, Object> query = call.getArgument(0);
			String id = (String) query.get("employeeId");
			assertEquals("tenant", query.get("tenantId"));
			assertEquals("unit", query.get("orgUnitId"));
			assertEquals("ACTIVE", query.get("status"));
			return rows("HEAD".equals(id) ? formalAssignment : assignment(id));
		});
	}

	@Test
	void skipsDeputyAndActingHeadsEvenWhenTheyComeFirst() throws Exception {
		FmOrgUnitHead deputy = head("DEPUTY_HEAD", 1);
		FmOrgUnitHead acting = head("ACTING_HEAD", 2);
		FmOrgUnitHead formal = head("HEAD", 3);

		when(heads.selectListByParams(anyMap(), anyString(), anyString()))
				.thenReturn(rows(deputy, acting, formal));
		assertEquals("HEAD", resolver.resolve(rule, "applicant").candidates().getFirst().account());
	}

	@Test
	void managerChainRejectsCycleThroughAnotherAssignmentOfInitiator() throws Exception {
		var employee = assignment("applicant");
		employee.setEmployeeOrgAssignmentId("a");
		employee.setDirectManagerAssignmentId("b");
		var manager = assignment("manager");
		manager.setEmployeeOrgAssignmentId("b");
		manager.setDirectManagerAssignmentId("c");
		var other = assignment("applicant");
		other.setEmployeeOrgAssignmentId("c");
		other.setManagerSource("NONE");
		when(assignments.selectListByParams(anyMap())).thenAnswer(call -> {
			Map<String, Object> query = call.getArgument(0);
			if ("Y".equals(query.get("isPrimary"))) {
				return rows(employee);
			}
			return rows("b".equals(query.get("employeeOrgAssignmentId")) ? manager : other);
		});
		rule.setResolverType("MANAGER_CHAIN");
		rule.setMaxResults(5);
		var result = resolver.resolve(rule, "applicant");
		assertEquals("ERROR", result.resultStatus());
		assertEquals(List.of(), result.candidates());

		manager.setManagerSource("NONE");
		var valid = resolver.resolve(rule, "applicant");
		assertEquals("RESOLVED", valid.resultStatus());
		assertEquals("manager", valid.candidates().getFirst().account());
	}

	@Test
	void expiredUnitAssignmentCannotReceiveApproval() throws Exception {
		formalAssignment.setEffectiveTo(new Date(0));
		when(heads.selectListByParams(anyMap(), anyString(), anyString()))
				.thenReturn(rows(head("HEAD", 1)));
		assertEquals("NOT_FOUND", resolver.resolve(rule, "applicant").resultStatus());
	}

	@Test
	void futureUnitAssignmentFallsThroughToEligibleActingHead() throws Exception {
		formalAssignment.setEffectiveFrom(new Date(Long.MAX_VALUE));
		when(heads.selectListByParams(anyMap(), anyString(), anyString()))
				.thenReturn(rows(head("HEAD", 1), head("ACTING_HEAD", 2)));
		assertEquals("ACTING_HEAD", resolver.resolve(rule, "applicant").candidates().getFirst().account());
	}

	private static FmEmployeeOrgAssignment assignment(String id) {
		var value = new FmEmployeeOrgAssignment();
		value.setEmployeeId(id);
		value.setOrgUnitId("unit");
		value.setStatus("ACTIVE");
		return value;
	}

	@SafeVarargs
	private static <T> DefaultResult<List<T>> rows(T... values) {
		var result = new DefaultResult<List<T>>();
		result.setValue(List.of(values));
		return result;
	}

	private static FmOrgUnitHead head(String type, int priority) {
		FmOrgUnitHead head = new FmOrgUnitHead();
		head.setHeadType(type);
		head.setEmployeeId(type);
		head.setOrgUnitHeadId(type);
		head.setPriority(priority);
		head.setStatus("ACTIVE");
		head.setEffectiveFrom(new Date(0));
		return head;
	}
}

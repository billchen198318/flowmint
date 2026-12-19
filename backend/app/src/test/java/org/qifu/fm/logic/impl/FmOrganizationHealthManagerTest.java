package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.qifu.fm.dto.view.FmOrgUnitView;
import org.qifu.fm.dto.view.FmOrganizationHealthIssueView;
import org.qifu.fm.entity.FmEmployee;
import org.qifu.fm.entity.FmEmployeeOrgAssignment;
import org.qifu.fm.entity.FmOrgUnitHead;

class FmOrganizationHealthManagerTest {
	private final FmOrganizationHealthLogicServiceImpl logic =
			new FmOrganizationHealthLogicServiceImpl(null, null, null, null, null, null);
	private final List<FmOrgUnitView> units = List.of(unit("Sales"), unit("Finance"));
	private final List<FmEmployee> employees = List.of(employee("A"), employee("B"), employee("C"));

	@Test
	void reportsSelfAcrossTwoAssignments() {
		var issues = inspect(job("a1", "A", "Sales", "a2"), job("a2", "A", "Finance", null));
		assertEquals(1, issues.size());
		assertEquals("DIRECT_MANAGER_SELF", issues.getFirst().code());
		assertEquals("a1", issues.getFirst().subjectId());
	}

	@Test
	void reportsReturningEmployeeWithBothDepartmentLabels() {
		var issues = inspect(job("a1", "A", "Sales", "b"), job("b", "B", "Sales", "a2"),
				job("a2", "A", "Finance", null));
		assertEquals(1, issues.size());
		var cycle = issues.getFirst();
		assertEquals("DIRECT_MANAGER_CYCLE", cycle.code());
		assertEquals(3, cycle.path().size());
		assertTrue(cycle.path().getFirst().contains("Sales"));
		assertTrue(cycle.path().getLast().contains("Finance"));
	}

	@Test
	void keepsSeparateChainsOfOneEmployeeIndependent() {
		assertTrue(inspect(job("a1", "A", "Sales", "b"), job("b", "B", "Sales", null),
				job("a2", "A", "Finance", "c"), job("c", "C", "Finance", null)).isEmpty());
	}

	@Test
	void reportsExactCycleOnlyOnceEvenWithIncomingLink() {
		var issues = inspect(job("a", "A", "Sales", "b"), job("b", "B", "Sales", "a"),
				job("c", "C", "Finance", "a"));
		assertEquals(1, issues.size());
		assertEquals("DIRECT_MANAGER_CYCLE", issues.getFirst().code());
	}

	@Test
	void multiplePrimaryEvidenceIdentifiesTheDepartments() {
		var first = job("a1", "A", "Sales", null);
		var second = job("a2", "A", "Finance", null);
		first.setIsPrimary("Y");
		second.setIsPrimary("Y");
		var issue = inspect(first, second).getFirst();
		assertEquals("PRIMARY_ASSIGNMENT_MULTIPLE", issue.code());
		assertTrue(issue.evidence().contains("Sales"));
		assertTrue(issue.evidence().contains("Finance"));
	}

	@Test
	void ignoresInvalidHeadWhenAnotherValidFormalHeadIsAvailable() {
		var subject = job("a", "A", "Sales", null);
		subject.setManagerSource("ORG_HEAD");
		var issues = logic.inspectManagers(units, employees,
				List.of(subject, job("b", "B", "Sales", null)), List.of(head("expired"), head("B")));
		assertTrue(issues.isEmpty());
	}

	@Test
	void parentHeadSkipsSelfWhenAnotherEligibleHeadExists() {
		units.getLast().setParentOrgUnitId("Sales");
		var subject = job("a1", "A", "Finance", null);
		subject.setManagerSource("PARENT_HEAD");
		var jobs = List.of(subject, job("a2", "A", "Sales", null), job("b", "B", "Sales", null));
		assertEquals("DIRECT_MANAGER_SELF", logic.inspectManagers(units, employees, jobs,
				List.of(head("A"))).getFirst().code());
		assertTrue(logic.inspectManagers(units, employees, jobs, List.of(head("A"), head("B"))).isEmpty());
	}

	@Test
	void organizationCyclesStillUseUnitIdsAndReportOnlyOnce() {
		units.getFirst().setParentOrgUnitId("Finance");
		units.getLast().setParentOrgUnitId("Sales");
		var issues = logic.inspectOrganization(units);
		assertEquals(1, issues.size());
		assertEquals("ORG_TREE_CYCLE", issues.getFirst().code());
		assertEquals(3, issues.getFirst().path().size());
	}

	@Test
	void missingEmployeeCannotSupplyAnExplicitManager() {
		var issues = inspect(job("a", "A", "Sales", "b"), job("b", "expired", "Sales", null));
		assertEquals("DIRECT_MANAGER_MISSING", issues.getFirst().code());
	}

	private List<FmOrganizationHealthIssueView> inspect(FmEmployeeOrgAssignment... jobs) {
		return logic.inspectManagers(units, employees, List.of(jobs), List.of());
	}

	private static FmEmployeeOrgAssignment job(String id, String employee, String unit, String manager) {
		var job = new FmEmployeeOrgAssignment();
		job.setEmployeeOrgAssignmentId(id);
		job.setEmployeeId(employee);
		job.setOrgUnitId(unit);
		job.setManagerSource(manager == null ? "NONE" : "EXPLICIT");
		job.setDirectManagerAssignmentId(manager);
		return job;
	}

	private static FmOrgUnitHead head(String employee) {
		var head = new FmOrgUnitHead();
		head.setHeadType("HEAD");
		head.setOrgUnitId("Sales");
		head.setEmployeeId(employee);
		return head;
	}

	private static FmEmployee employee(String id) {
		var employee = new FmEmployee();
		employee.setEmployeeId(id);
		employee.setEmployeeNo(id);
		employee.setDisplayName(id);
		return employee;
	}

	private static FmOrgUnitView unit(String id) {
		var unit = new FmOrgUnitView();
		unit.setOrgUnitId(id);
		unit.setUnitCode(id);
		unit.setUnitName(id);
		return unit;
	}
}

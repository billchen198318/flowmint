package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.fm.domain.tenant.FmTenantAccessGuard;
import org.qifu.fm.dto.command.FmEmployeeOrgAssignmentCommand;
import org.qifu.fm.dto.view.FmOrgUnitView;
import org.qifu.fm.entity.FmEmployee;
import org.qifu.fm.entity.FmEmployeeOrgAssignment;
import org.qifu.fm.entity.FmOrgTitle;
import org.qifu.fm.service.IFmEmployeeOrgAssignmentService;
import org.qifu.fm.service.IFmEmployeeService;
import org.qifu.fm.service.IFmOrgTitleService;
import org.qifu.fm.service.IFmOrgUnitVersionService;

class FmEmployeeOrgAssignmentRulesTest {

    @Test
    void expiredEmployeeCannotBeSelectedOrSavedAsManager() throws Exception {
        Fixture fixture = new Fixture();
        fixture.manager.setEffectiveTo(new Date(0));
        fixture.assignments(List.of(fixture.reporting("M", "OTHER", null)));
        assertEquals(0, fixture.logic.managerOptions("E-OID").getValue().size());
        assertThrows(ServiceException.class, () -> fixture.logic.save(
                fixture.command("EXPLICIT", "M", "N", new Date(), null)));
        verify(fixture.assignmentService, never()).insert(any(FmEmployeeOrgAssignment.class));
    }

    @Test
    void futureEmployeeCannotBeSelectedOrSavedAsManager() throws Exception {
        Fixture fixture = new Fixture();
        fixture.manager.setEffectiveFrom(new Date(Long.MAX_VALUE));
        fixture.assignments(List.of(fixture.reporting("M", "OTHER", null)));
        assertThrows(ServiceException.class, () -> fixture.logic.save(
                fixture.command("EXPLICIT", "M", "N", new Date(), null)));
        assertEquals(0, fixture.logic.managerOptions("E-OID").getValue().size());
        verify(fixture.assignmentService, never()).insert(any(FmEmployeeOrgAssignment.class));
    }

    @Test
    void rejectsManagerWhoWillHaveLeftBeforeNewAssignmentStarts() throws Exception {
        Fixture fixture = new Fixture();
        var manager = fixture.reporting("M", "OTHER", null);
        Date boundary = new Date(System.currentTimeMillis() + 86_400_000L);
        manager.setEffectiveTo(boundary);
        fixture.assignments(List.of(manager));
        assertThrows(ServiceException.class, () -> fixture.logic.save(
                fixture.command("EXPLICIT", "M", "N", boundary, null)));
        verify(fixture.assignmentService, never()).insert(any(FmEmployeeOrgAssignment.class));
    }

    @Test
    void rejectsIndirectCycleThroughAnotherAssignmentOfCurrentEmployee() throws Exception {
        Fixture fixture = new Fixture();
        fixture.assignments(List.of(fixture.reporting("M", "OTHER", "N"),
                fixture.reporting("N", "THIRD", "A"), fixture.reporting("A", "EMP-1", null)));
        assertThrows(ServiceException.class, () -> fixture.logic.save(
                fixture.command("EXPLICIT", "M", "N", new Date(), null)));
        verify(fixture.assignmentService, never()).insert(any(FmEmployeeOrgAssignment.class));
    }

    @Test
    void extendingAnExpiredAssignmentCannotCloseAManagerCycle() throws Exception {
        Fixture fixture = new Fixture();
        var current = fixture.reporting("A", "EMP-1", null);
        current.setTenantId("T-1");
        current.setEffectiveTo(new Date(1));
        var stored = new DefaultResult<FmEmployeeOrgAssignment>();
        stored.setValue(current);
        when(fixture.assignmentService.selectByPrimaryKey("A")).thenReturn(stored);
        fixture.assignments(List.of(current, fixture.reporting("M", "OTHER", "A")));
        var command = new FmEmployeeOrgAssignmentCommand("A", "E-OID", "U-1", "TITLE-1",
                "EXPLICIT", "M", "N", "ACTIVE", new Date(), null);
        assertThrows(ServiceException.class, () -> fixture.logic.save(command));
        verify(fixture.assignmentService, never()).update(any(FmEmployeeOrgAssignment.class));
    }

    @Test
    void allowsChainWhenLinksNeverShareAnEffectivePeriod() throws Exception {
        Fixture fixture = new Fixture();
        Date boundary = new Date(System.currentTimeMillis() + 86_400_000L);
        var manager = fixture.reporting("M", "OTHER", "N");
        manager.setEffectiveTo(boundary);
        var later = fixture.reporting("N", "THIRD", "A");
        later.setEffectiveFrom(boundary);
        fixture.assignments(List.of(manager, later, fixture.reporting("A", "EMP-1", null)));
        assertDoesNotThrow(() -> fixture.logic.save(
                fixture.command("EXPLICIT", "M", "N", new Date(), null)));
        verify(fixture.assignmentService).insert(any(FmEmployeeOrgAssignment.class));
    }

    @Test
    void ignoresChainLinkThatEndsBeforeNewAssignmentStarts() throws Exception {
        Fixture fixture = new Fixture();
        Date boundary = new Date(System.currentTimeMillis() + 86_400_000L);
        var earlier = fixture.reporting("A", "EMP-1", null);
        earlier.setEffectiveTo(boundary);
        fixture.assignments(List.of(fixture.reporting("M", "OTHER", "A"), earlier));
        assertDoesNotThrow(() -> fixture.logic.save(
                fixture.command("EXPLICIT", "M", "N", boundary, null)));
        verify(fixture.assignmentService).insert(any(FmEmployeeOrgAssignment.class));
    }

    @Test
    void rejectsFutureExplicitManagerAssignment() throws Exception {
        Fixture fixture = new Fixture();
        FmEmployeeOrgAssignment manager = fixture.assignment("MANAGER", "N",
                new Date(System.currentTimeMillis() + 86_400_000L), null);
        manager.setEmployeeOrgAssignmentId("MANAGER-ID");
        manager.setEmployeeId("OTHER");
        fixture.assignments(List.of(manager));

        assertThrows(ServiceException.class, () -> fixture.logic.save(
                fixture.command("EXPLICIT", "MANAGER-ID", "N",
                        new Date(), null)));
    }

    @Test
    void allowsNextPrimaryAssignmentAfterPreviousPeriodEnds() throws Exception {
        Fixture fixture = new Fixture();
        Date start = new Date(System.currentTimeMillis() + 86_400_000L);
        FmEmployeeOrgAssignment previous = fixture.assignment("OLD", "Y",
                new Date(System.currentTimeMillis() - 86_400_000L), start);
        fixture.assignments(List.of(previous));

        assertDoesNotThrow(() -> fixture.logic.save(
                fixture.command("NONE", null, "Y", start, null)));
        verify(fixture.assignmentService).insert(any(FmEmployeeOrgAssignment.class));
    }

    @Test
    void deactivatingFutureAssignmentKeepsValidDateRange() throws Exception {
        Fixture fixture = new Fixture();
        FmEmployeeOrgAssignment future = fixture.assignment("FUTURE", "N",
                new Date(System.currentTimeMillis() + 86_400_000L), null);
        future.setTenantId("T-1");
        future.setEmployeeId("EMP-1");
        DefaultResult<FmEmployeeOrgAssignment> result = new DefaultResult<>();
        result.setValue(future);
        when(fixture.assignmentService.selectByPrimaryKey("FUTURE")).thenReturn(result);
        fixture.assignments(List.of(future));

        assertDoesNotThrow(() -> fixture.logic.deactivate("E-OID", "FUTURE"));
        assertEquals("INACTIVE", future.getStatus());
        assertNull(future.getEffectiveTo());
        verify(fixture.assignmentService).update(future);
    }

    @Test
    void deactivatingAtStartPreservesScheduledEnd() {
        FmEmployeeOrgAssignment assignment = new FmEmployeeOrgAssignment();
        assignment.setStatus("ACTIVE");
        assignment.setEffectiveFrom(new Date(1000));
        assignment.setEffectiveTo(new Date(2000));

        FmEmployeeOrgAssignmentLogicServiceImpl.deactivateAt(assignment, new Date(1000));

        assertEquals("INACTIVE", assignment.getStatus());
        assertEquals(new Date(2000), assignment.getEffectiveTo());
    }

    private static final class Fixture {
        final FmEmployee manager = new FmEmployee();
        final IFmEmployeeService employeeService = mock(IFmEmployeeService.class);
        final IFmEmployeeOrgAssignmentService assignmentService = mock(IFmEmployeeOrgAssignmentService.class);
        final IFmOrgUnitVersionService unitService = mock(IFmOrgUnitVersionService.class);
        final IFmOrgTitleService titleService = mock(IFmOrgTitleService.class);
        final FmEmployeeOrgAssignmentLogicServiceImpl logic;

        Fixture() throws Exception {
            FmEmployee employee = new FmEmployee();
            employee.setOid("E-OID");
            employee.setTenantId("T-1");
            employee.setEmployeeId("EMP-1");
            DefaultResult<FmEmployee> employeeResult = new DefaultResult<>();
            employeeResult.setValue(employee);
            when(employeeService.selectByPrimaryKey("E-OID")).thenReturn(employeeResult);
            DefaultResult<List<FmEmployee>> employees = new DefaultResult<>();
            manager.setEmployeeId("OTHER");
            manager.setEmployeeNo("E2");
            manager.setStatus("ACTIVE");
            manager.setTenantId("T-1");
            employees.setValue(List.of(manager));
            when(employeeService.selectListByParams(anyMap(), anyString(), anyString()))
                    .thenReturn(employees);
            FmOrgUnitView unit = new FmOrgUnitView();
            unit.setOrgUnitId("U-1");
            unit.setUnitCode("U");
            unit.setUnitName("Unit");
            DefaultResult<List<FmOrgUnitView>> units = new DefaultResult<>();
            units.setValue(List.of(unit));
            when(unitService.selectCurrentTree(anyMap())).thenReturn(units);
            FmOrgTitle title = new FmOrgTitle();
            title.setTitleId("TITLE-1");
            title.setTitleCode("TITLE");
            title.setTitleName("Title");
            DefaultResult<List<FmOrgTitle>> titles = new DefaultResult<>();
            titles.setValue(List.of(title));
            when(titleService.selectListByParams(anyMap(), anyString(), anyString()))
                    .thenReturn(titles);
            logic = new FmEmployeeOrgAssignmentLogicServiceImpl(employeeService,
                    assignmentService, unitService, titleService,
                    mock(FmTenantAccessGuard.class));
        }

        void assignments(List<FmEmployeeOrgAssignment> values) throws Exception {
            DefaultResult<List<FmEmployeeOrgAssignment>> result = new DefaultResult<>();
            result.setValue(values);
            when(assignmentService.selectListByParams(anyMap(), anyString(), anyString()))
                    .thenReturn(result);
        }

        FmEmployeeOrgAssignment reporting(String id, String employeeId, String nextId) {
            var item = assignment(id, "N", new Date(0), null);
            item.setEmployeeOrgAssignmentId(id);
            item.setEmployeeId(employeeId);
            item.setOrgUnitId("U-1");
            item.setManagerSource(nextId == null ? "NONE" : "EXPLICIT");
            item.setDirectManagerAssignmentId(nextId);
            return item;
        }

        FmEmployeeOrgAssignment assignment(String oid, String primary, Date from, Date to) {
            FmEmployeeOrgAssignment value = new FmEmployeeOrgAssignment();
            value.setOid(oid);
            value.setIsPrimary(primary);
            value.setStatus("ACTIVE");
            value.setEffectiveFrom(from);
            value.setEffectiveTo(to);
            return value;
        }

        FmEmployeeOrgAssignmentCommand command(String source, String managerId,
                String primary, Date from, Date to) {
            return new FmEmployeeOrgAssignmentCommand(null, "E-OID", "U-1", "TITLE-1",
                    source, managerId, primary, "ACTIVE", from, to);
        }
    }
}

package org.qifu.fm.domain.validation;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.DriverManager;
import java.util.Date;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.qifu.fm.entity.FmApiClient;
import org.qifu.fm.entity.FmEmployee;
import org.qifu.fm.entity.FmEmployeeOrgAssignment;
import org.qifu.fm.entity.FmSystemTaskIncidentAction;
import org.qifu.fm.entity.FmTaskAction;
import org.qifu.fm.entity.FmTaskParallelAddSign;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.entity.FmWorkflowDelegation;

class FmWriteValidationTest {
    private static void valid(Object row) {
        assertDoesNotThrow(() -> FmWriteValidation.validate(row, true, null));
    }

    private static void invalid(Object row) {
        assertThrows(IllegalArgumentException.class, () -> FmWriteValidation.validate(row, true, null));
    }

    @Test
    void auditCodesIncludeAllAddSignActionsButNotSnapshotOnlyCodes() {
        var row = new FmTaskAction();
        invalid(row);
        for (var type : FmTaskActionType.values()) {
            row.setActionType(type.name());
            valid(row);
        }
        assertEquals(FmTaskActionType.ADD_SIGN_COMPLETE, FmTaskActionType.require("ADD_SIGN_COMPLETE"));
        row.setActionType("SYSTEM_TASK_APPLY");
        invalid(row);
        row.setActionType("approve");
        invalid(row);
    }

    @Test
    void flagsAndReminderMustAgreeWithDueHours() {
        var row = new FmTaskPolicy();
        row.setAllowAddSign("Y");
        row.setDueHours(12);
        row.setReminderBeforeHours(11);
        valid(row);
        row.setReminderBeforeHours(12);
        invalid(row);
        row.setDueHours(null);
        invalid(row);
        row.setReminderBeforeHours(null);
        row.setAllowAddSign("yes");
        invalid(row);
    }

    @Test
    void validateMergedUpdateAgainstTheLockedRowWithoutDatabaseChecks() throws Exception {
        try (var db = DriverManager.getConnection("jdbc:h2:mem:validateFmPartial")) {
            db.setAutoCommit(false);
            try (var sql = db.createStatement()) {
                sql.execute("create table fm_task_policy(oid varchar primary key, due_hours int, reminder_before_hours int)");
                sql.execute("insert into fm_task_policy values ('a', 12, 8)");
            }
            var row = new FmTaskPolicy();
            row.setOid("a");
            row.setDueHours(8);
            assertThrows(IllegalArgumentException.class, () -> FmWriteValidation.validate(row, false, () -> db));
            row.setDueHours(9);
            FmWriteValidation.validate(row, false, () -> db);
            row.setDueHours(null);
            row.setReminderBeforeHours(13);
            assertThrows(IllegalArgumentException.class, () -> FmWriteValidation.validate(row, false, () -> db));
            db.rollback();
        }
    }

    @Test
    void dateRangesAndManagerSource() {
        var emp = new FmEmployee();
        emp.setEffectiveFrom(new Date(1));
        emp.setEffectiveTo(new Date(1));
        invalid(emp);
        emp.setEffectiveTo(new Date(2));
        valid(emp);
        var row = new FmEmployeeOrgAssignment();
        row.setManagerSource("EXPLICIT");
        invalid(row);
        row.setDirectManagerAssignmentId("m");
        valid(row);
        row.setManagerSource("NONE");
        invalid(row);
    }

    @Test
    void selfDelegationCannotUseDifferentCase() {
        var row = new FmWorkflowDelegation();
        row.setPrincipalAccount("Alice");
        row.setDelegateAccount("alice");
        row.setEffectiveFrom(new Date(1));
        row.setEffectiveTo(new Date(2));
        invalid(row);
        row.setDelegateAccount("Bob");
        valid(row);
    }

    @Test
    void countersCannotOverflowOrExceedTheBatch() {
        var row = new FmTaskParallelAddSign();
        row.setStatus("WAITING");
        row.setTotalCount(2);
        row.setCompletedCount(2);
        row.setAgreeCount(1);
        row.setDisagreeCount(1);
        valid(row);
        row.setTotalCount(1);
        invalid(row);
        row.setTotalCount(2);
        row.setDisagreeCount(Integer.MAX_VALUE);
        invalid(row);
    }

    @Test
    void validateIncidentChangeCombinations() {
        var row = new FmSystemTaskIncidentAction();
        row.setActionNo(1);
        row.setFromStatus("OPEN");
        row.setToStatus("OPEN");
        invalid(row);
        row.setActionType("RETRY");
        invalid(row);
        row.setExpectedGeneration(1);
        valid(row);
        row.setActionType("RECALCULATE");
        row.setToStatus("IGNORED");
        invalid(row);
        row.setTargetInvocationId("t");
        row.setRequestSha256("a".repeat(64));
        valid(row);
    }

    @Test
    void apiClientRejectsMalformedAndTrailingJson() {
        var row = new FmApiClient();
        row.setSystemType("ERP");
        row.setAllowedInitiatorAccounts("[]");
        row.setAllowedProcessIds("[]");
        row.setAllowedScopes("[]");
        row.setIpAllowlist("[]");
        valid(row);
        for (String bad : new String[] {"", "[", "[] []", "not-json"}) {
            row.setIpAllowlist(bad);
            invalid(row);
        }
    }

    @Test
    void commandMapsCannotBypassEntityValidation() {
        for (String id : new String[] {"FmProcessInstanceMapper.updateStatus",
                "FmSystemTaskAttemptMapper.finish", "FmSystemTaskExecutionMapper.finishReady",
                "FmTaskParallelAddSignMemberMapper.completePending"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> FmWriteValidation.validateCommand(id, Map.of("status", "X", "targetStatus", "X")));
        }
        FmWriteValidation.validateCommand("FmProcessInstanceMapper.updateStatus", Map.of("targetStatus", "COMPLETED"));
    }
}

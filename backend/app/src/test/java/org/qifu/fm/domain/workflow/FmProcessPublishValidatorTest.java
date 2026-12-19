package org.qifu.fm.domain.workflow;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;
import org.qifu.fm.domain.resolver.IFmAssignmentResolverService;
import org.qifu.fm.dto.command.FmProcessPublishCommand;
import org.qifu.fm.dto.view.FmResolverCandidateView;
import org.qifu.fm.dto.view.FmResolverPreviewView;
import org.qifu.fm.entity.FmTaskAssignmentRule;
import org.qifu.fm.entity.FmTaskFormRule;
import org.qifu.fm.entity.FmTaskPolicy;

class FmProcessPublishValidatorTest {

    private final FmProcessPublishValidator validator = new FmProcessPublishValidator();

    @Test
    void requiresPreviewInputOnlyForActiveRules() {
        var resolver = mock(IFmAssignmentResolverService.class);
        var rule = activeRule("review");
        var missing = new FmProcessPublishCommand("v", 0, null, null);
        assertThrows(ServiceException.class, () -> validator.validatePreview(missing, List.of(rule), resolver));
        rule.setStatus("INACTIVE");
        assertDoesNotThrow(() -> validator.validatePreview(missing, List.of(rule), resolver));
        verifyNoInteractions(resolver);
    }

    @Test
    void reportsEveryFailedPreviewAlongsideStaticErrors() throws Exception {
        var resolver = mock(IFmAssignmentResolverService.class);
        var command = new FmProcessPublishCommand("v", 0, " user ", Map.of("amount", 15));
        Map<String, Object> variables = Map.of("form", command.formData());
        var first = activeRule("review");
        var second = activeRule("finance");
        var third = activeRule("final");
        when(resolver.resolve(first, "user", variables)).thenThrow(new ServiceException("invalid"));
        when(resolver.resolve(second, "user", variables)).thenReturn(
                new FmResolverPreviewView("finance", 1, "ACCOUNT", "NOT_FOUND", "missing", List.of()));
        when(resolver.resolve(third, "user", variables)).thenReturn(
                new FmResolverPreviewView("final", 1, "ACCOUNT", "RESOLVED", "", List.of()));
        var error = assertThrows(ServiceException.class, () -> FmProcessPublishValidator.validateTogether(
                () -> { throw new ServiceException("gateway"); },
                () -> validator.validatePreview(command, List.of(first, second, third), resolver)));
        for (String detail : List.of("gateway", "review", "invalid", "finance", "missing", "final")) {
            assertTrue(error.getMessage().contains(detail), error.getMessage());
        }
    }

    @Test
    void acceptsResolvedPreviewWithCandidates() throws Exception {
        var resolver = mock(IFmAssignmentResolverService.class);
        var command = new FmProcessPublishCommand("v", 0, "user", Map.of());
        var rule = activeRule("review");
        when(resolver.resolve(rule, "user", Map.of("form", command.formData()))).thenReturn(
                new FmResolverPreviewView("review", 1, "ACCOUNT", "RESOLVED", "",
                        List.of(new FmResolverCandidateView("e", "manager", "Manager"))));
        validator.validatePreview(command, List.of(rule), resolver);
    }

    @Test
    void acceptsCompleteTaskConfiguration() {
        assertDoesNotThrow(() -> validator.validate(Set.of("review", "correction"),
                List.of(form("review"), form("correction")),
                List.of(policy("review", "SINGLE", "Y"),
                        policy("correction", "APPLICANT_CORRECTION", "N")),
                List.of(activeRule("review"))));
    }

    @Test
    void combinesBusinessErrorsButPropagatesUnexpectedFailures() {
        ServiceException error = assertThrows(ServiceException.class, () ->
                FmProcessPublishValidator.validateTogether(
                        () -> { throw new ServiceException("form"); },
                        () -> { throw new ServiceException("gateway"); }));
        org.junit.jupiter.api.Assertions.assertEquals("form\ngateway", error.getMessage());
        assertThrows(IllegalStateException.class, () ->
                FmProcessPublishValidator.validateTogether(
                        () -> { throw new IllegalStateException(); }));
    }

    @Test
    void reportsIndependentTaskErrorsTogether() {
        ServiceException error = assertThrows(ServiceException.class, () -> validator.validate(
                Set.of("review", "other"), List.of(), List.of(policy("review", "SINGLE", "N")),
                List.of(activeRule("removed"))));
        for (String detail : List.of("表單規則", "Task Policy", "removed", "啟用中的指派規則")) {
            org.junit.jupiter.api.Assertions.assertTrue(error.getMessage().contains(detail), error.getMessage());
        }
    }

    @Test
    void rejectsMissingAndDuplicateConfiguration() {
        assertThrows(ServiceException.class, () -> validator.validate(Set.of("review"),
                List.of(), List.of(policy("review", "SINGLE", "N")),
                List.of(activeRule("review"))));
        assertThrows(ServiceException.class, () -> validator.validate(Set.of("review"),
                List.of(form("review"), form("review")),
                List.of(policy("review", "SINGLE", "N")),
                List.of(activeRule("review"))));
    }

    @Test
    void rejectsStaleTaskConfiguration() {
        assertThrows(ServiceException.class, () -> validator.validate(Set.of("review"),
                List.of(form("review"), form("removedTask")),
                List.of(policy("review", "SINGLE", "N")),
                List.of(activeRule("review"))));
        assertThrows(ServiceException.class, () -> validator.validate(Set.of("review"),
                List.of(form("review")),
                List.of(policy("review", "SINGLE", "N")),
                List.of(activeRule("review"), activeRule("removedTask"))));
    }

    @Test
    void rejectsReturnWithoutCorrectionTaskAndMissingActiveAssignment() {
        assertThrows(ServiceException.class, () -> validator.validate(Set.of("review"),
                List.of(form("review")),
                List.of(policy("review", "SINGLE", "Y")),
                List.of(activeRule("review"))));
        assertThrows(ServiceException.class, () -> validator.validate(Set.of("review"),
                List.of(form("review")),
                List.of(policy("review", "SINGLE", "N")), List.of()));
    }

    private FmTaskFormRule form(String taskKey) {
        FmTaskFormRule value = new FmTaskFormRule();
        value.setTaskDefKey(taskKey);
        return value;
    }

    private FmTaskPolicy policy(String taskKey, String assignmentMode, String allowReturn) {
        FmTaskPolicy value = new FmTaskPolicy();
        value.setTaskDefKey(taskKey);
        value.setAssignmentMode(assignmentMode);
        value.setAllowReturn(allowReturn);
        return value;
    }

    private FmTaskAssignmentRule activeRule(String taskKey) {
        FmTaskAssignmentRule value = new FmTaskAssignmentRule();
        value.setTaskDefKey(taskKey);
        value.setStatus("ACTIVE");
        return value;
    }
}

package org.qifu.fm.domain.externalapi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.base.util.UserLocalUtils;
import org.qifu.fm.dto.command.FmProcessSubmitCommand;
import org.qifu.fm.dto.external.FmExternalRequestSubmitRequest;
import org.qifu.fm.dto.view.FmProcessSubmitView;
import org.qifu.fm.entity.FmApiRequest;
import org.qifu.fm.entity.FmEmployee;
import org.qifu.fm.entity.FmEmployeeOrgAssignment;
import org.qifu.fm.entity.FmFormVersion;
import org.qifu.fm.entity.FmProcessVersion;
import org.qifu.fm.entity.FmTaskFormRule;
import org.qifu.fm.logic.IFmProcessRuntimeLogicService;
import org.qifu.fm.service.IFmApiRequestService;
import org.qifu.fm.service.IFmEmployeeOrgAssignmentService;
import org.qifu.fm.service.IFmEmployeeService;
import org.qifu.fm.service.IFmFormVersionService;
import org.qifu.fm.service.IFmProcessVersionService;
import org.qifu.fm.service.IFmTaskFormRuleService;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import tools.jackson.databind.ObjectMapper;

class FmExternalSubmitTransactionTest {
    private final IFmApiRequestService requests = mock(IFmApiRequestService.class);
    private final IFmProcessRuntimeLogicService runtime = mock(IFmProcessRuntimeLogicService.class);
    private final IFmProcessVersionService processes = mock(IFmProcessVersionService.class);
    private final IFmFormVersionService forms = mock(IFmFormVersionService.class);
    private final IFmTaskFormRuleService rules = mock(IFmTaskFormRuleService.class);
    private final IFmEmployeeService employees = mock(IFmEmployeeService.class);
    private final IFmEmployeeOrgAssignmentService assignments =
            mock(IFmEmployeeOrgAssignmentService.class);
    private final RecordingTransactions transactions = new RecordingTransactions();

    @AfterEach
    void clearContext() {
        FmExternalApiContext.clear();
    }

    @Test
    void stampsClientAndRestoresAuditContextOnNonDuplicateFailure() throws Exception {
        var service = service();
        var previous = UserLocalUtils.getUserInfo();
        when(requests.insert(any(FmApiRequest.class))).thenAnswer(call -> {
            assertEquals("CLIENT", UserLocalUtils.getUserInfo().getUserId());
            throw new org.springframework.dao.DataIntegrityViolationException("missing field");
        });
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> service.submit(OffsetDateTime.now(), request(), "key"));
        assertEquals(previous, UserLocalUtils.getUserInfo());
    }

    @Test
    void omittedApplicantDefaultsToInitiatorInLedgerAndRuntime() throws Exception {
        var service = service();
        when(requests.updateResult(any())).thenReturn(1);
        var input = new FmExternalRequestSubmitRequest("process", 1, "form", 1, "hash",
                Map.of(), "starter", null, null, null, null);
        service.submit(OffsetDateTime.now(), input, "key");
        var command = ArgumentCaptor.forClass(FmProcessSubmitCommand.class);
        verify(runtime).submitAs(command.capture(), eq("starter"));
        assertEquals("starter", command.getValue().ownerAccount());
        var ledger = ArgumentCaptor.forClass(FmApiRequest.class);
        verify(requests).insert(ledger.capture());
        assertEquals("starter", ledger.getValue().getApplicantAccount());
    }

    @Test
    void explicitlyBoundRetiredVersionCanStillStartItsPublishedProcess() throws Exception {
        var service = service();
        when(requests.updateResult(any())).thenReturn(1);
        var retired = new FmFormVersion();
        retired.setVersionStatus("RETIRED");
        retired.setVersionNo(1);
        retired.setContentSha256("hash");
        when(forms.selectListByParams(anyMap()))
                .thenAnswer(call -> {
                    Map<String, Object> query = call.getArgument(0);
                    return result("RETIRED".equals(query.getOrDefault("versionStatus", "RETIRED"))
                            ? List.of(retired) : List.<FmFormVersion>of());
                });
        var response = service.submit(OffsetDateTime.now(), request(), "key");
        assertEquals(1, response.formVersionNo());
        verify(runtime).submitAs(any(), eq("starter"));
    }

    @Test
    void rejectsUnboundAndTaskOnlyVersionsBeforeReservation() throws Exception {
        var service = service();
        when(rules.findByVersion("tenant", "process", 1)).thenReturn(
                List.of(rule(2, true), rule(1, false)));
        assertThrows(ServiceException.class, () -> service.submit(OffsetDateTime.now(), request(), "key"));
        when(rules.findByVersion("tenant", "process", 1)).thenReturn(List.of(rule(2, true)));
        assertThrows(ServiceException.class, () -> service.submit(OffsetDateTime.now(), request(), "key"));
        verifyNoInteractions(runtime);
        assertEquals(0, transactions.commits);
        assertEquals(0, transactions.rollbacks);
    }

    @Test
    void blankApplicantIsNotTreatedAsOmitted() throws Exception {
        var service = service();
        var input = new FmExternalRequestSubmitRequest("process", 1, "form", 1, "hash",
                Map.of(), "starter", " ", null, null, null);
        assertThrows(ServiceException.class, () -> service.submit(OffsetDateTime.now(), input, "key"));
        verifyNoInteractions(runtime, requests);
    }

    @Test
    void ledgerUpdateConflictRollsBackProcessSubmissionAndReservation() throws Exception {
        FmExternalRequestSubmitService service = service();
        when(requests.updateResult(any(FmApiRequest.class))).thenReturn(0);

        assertThrows(ServiceException.class, () -> service.submit(
                OffsetDateTime.now(), request(), "same-key"));

        verify(runtime).submitAs(any(), eq("starter"));
        assertEquals(0, transactions.commits);
        assertEquals(1, transactions.rollbacks);
    }

    @Test
    void successfulLedgerUpdateCommitsWithProcessSubmission() throws Exception {
        FmExternalRequestSubmitService service = service();
        when(requests.updateResult(any(FmApiRequest.class))).thenReturn(1);

        service.submit(OffsetDateTime.now(), request(), "same-key");

        assertEquals(1, transactions.commits);
        assertEquals(0, transactions.rollbacks);
    }

    @Test
    void invalidTimeAndRevokedProcessAccessCannotReadReplayLedger() throws Exception {
        var service = service();
        assertThrows(ServiceException.class,
                () -> service.submit(OffsetDateTime.now().minusHours(1), request(), "same-key"));
        FmExternalApiContext.set(new FmExternalApiPrincipal("tenant", "client", "CLIENT",
                "key", Set.of("runtime.request.submit"), Set.of(),
                Set.of("starter"), 60, 1000, "192.0.2.1"));
        assertThrows(ServiceException.class,
                () -> service.submit(OffsetDateTime.now(), request(), "same-key"));
        verifyNoInteractions(requests, runtime);
    }

    @Test
    void successfulRequestReplaysAfterVersionRetirementWithoutResubmitting() throws Exception {
        var service = service();
        when(requests.updateResult(any(FmApiRequest.class))).thenReturn(1);
        var original = service.submit(OffsetDateTime.now(), request(), "same-key");
        var saved = ArgumentCaptor.forClass(FmApiRequest.class);
        verify(requests).updateResult(saved.capture());
        when(requests.findByIdempotency(eq("tenant"), eq("client"), any()))
                .thenReturn(saved.getValue());
        when(processes.selectListByParams(anyMap(), eq("VERSION_NO"), eq("DESC")))
                .thenReturn(result(List.of()));
        when(forms.selectListByParams(anyMap()))
                .thenReturn(result(List.of()));

        var replay = service.submit(OffsetDateTime.now(), request(), "same-key");
        assertTrue(replay.idempotentReplay());
        assertEquals(original.processInstanceId(), replay.processInstanceId());
        assertEquals(original.documentNumber(), replay.documentNumber());
        var changed = new FmExternalRequestSubmitRequest("process", 1, "form", 1, "hash",
                Map.of("amount", 20), "starter", "applicant", null, null, null);
        var mismatch = assertThrows(FmExternalApiConflictException.class,
                () -> service.submit(OffsetDateTime.now(), changed, "same-key"));
        assertEquals("IDEMPOTENCY_PAYLOAD_MISMATCH", mismatch.getCode());
        verify(runtime).submitAs(any(), eq("starter"));
        assertEquals(1, transactions.commits);
    }

    private FmExternalRequestSubmitService service() throws ServiceException {
        FmExternalApiContext.set(new FmExternalApiPrincipal("tenant", "client", "CLIENT",
                "key", Set.of("runtime.request.submit"), Set.of("process"),
                Set.of("starter"), 60, 1000, "192.0.2.1"));
        FmProcessVersion process = new FmProcessVersion();
        process.setVersionNo(1);
        FmFormVersion form = new FmFormVersion();
        form.setVersionNo(1);
        form.setVersionStatus("PUBLISHED");
        form.setContentSha256("hash");
        FmEmployee employee = new FmEmployee();
        employee.setEmployeeId("employee");
        FmEmployeeOrgAssignment assignment = new FmEmployeeOrgAssignment();
        assignment.setEmployeeOrgAssignmentId("assignment");
        assignment.setOrgUnitId("org");
        when(processes.selectListByParams(anyMap(), eq("VERSION_NO"), eq("DESC")))
                .thenReturn(result(List.of(process)));
        when(rules.findByVersion("tenant", "process", 1)).thenReturn(List.of(rule(1, true)));
        when(forms.selectListByParams(anyMap()))
                .thenReturn(result(List.of(form)));
        when(employees.selectListByParams(anyMap())).thenReturn(result(List.of(employee)));
        when(assignments.selectListByParams(anyMap())).thenReturn(result(List.of(assignment)));
        when(runtime.submitAs(any(), eq("starter"))).thenReturn(result(
                new FmProcessSubmitView("business", "number", "form-data",
                        "process-instance", "RUNNING")));
        return new FmExternalRequestSubmitService(requests, runtime, processes, forms, rules,
                employees, assignments, transactions, new ObjectMapper());
    }

    private FmTaskFormRule rule(int version, boolean start) {
        var rule = new FmTaskFormRule();
        rule.setFormId("form");
        rule.setFormVersionNo(version);
        rule.setFieldPolicy("{\"startForm\":" + start + "}");
        return rule;
    }

    private FmExternalRequestSubmitRequest request() {
        return new FmExternalRequestSubmitRequest("process", 1, "form", 1, "hash",
                Map.of(), "starter", "applicant", null, null, null);
    }

    private <T> DefaultResult<T> result(T value) {
        DefaultResult<T> result = new DefaultResult<>();
        result.setValue(value);
        return result;
    }

    private static final class RecordingTransactions extends AbstractPlatformTransactionManager {
        private int commits;
        private int rollbacks;

        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) {
            assertEquals(TransactionDefinition.ISOLATION_READ_COMMITTED, definition.getIsolationLevel());
        }
        @Override protected void doCommit(DefaultTransactionStatus status) { commits++; }
        @Override protected void doRollback(DefaultTransactionStatus status) { rollbacks++; }
    }
}

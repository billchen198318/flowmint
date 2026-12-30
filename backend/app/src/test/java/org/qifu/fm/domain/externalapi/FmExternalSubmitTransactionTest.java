package org.qifu.fm.domain.externalapi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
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
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.qifu.fm.mapper.FmApiRequestMapper;
import org.qifu.fm.service.impl.FmApiRequestServiceImpl;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.base.util.UserLocalUtils;
import org.qifu.fm.controller.FmExternalRequestController;
import org.qifu.fm.dto.command.FmProcessSubmitCommand;
import org.qifu.fm.dto.external.FmExternalRequest;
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

    @Test
    void lostResponseReplaysCommittedDocumentWithoutStartingAnotherProcess() throws Exception {
        try (var source = new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MariaDB", true)) {
            var db = new JdbcTemplate(source);
            var ledger = createLedger(source, db);
            var manager = new DataSourceTransactionManager(source);
            var first = service(ledger, manager);
            first.submit(OffsetDateTime.now(), request(), "lost-response"); // Drop the committed response.
            var submitted = db.queryForObject(
                    "SELECT COMPLETED_AT FROM fm_api_request WHERE REQUEST_STATUS='SUCCEEDED'",
                    java.sql.Timestamp.class);
            FmExternalApiContext.clear();
            var retry = service(ledger, manager);
            var replay = retry.submit(OffsetDateTime.now(), request(), "lost-response");
            assertTrue(replay.idempotentReplay());
            assertEquals("process-instance", replay.processInstanceId());
            assertEquals("process-instance", replay.flowableProcessInstanceId());
            assertEquals("number", replay.documentNumber());
            assertEquals("business", replay.businessKey());
            assertEquals("form-data", replay.formDataId());
            assertEquals(submitted.getTime(), replay.submittedAt().getTime());
            assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM fm_api_request", Integer.class));
            verify(runtime).submitAs(any(), eq("starter"));
        }
    }

    private IFmApiRequestService createLedger(SingleConnectionDataSource source, JdbcTemplate db)
            throws Exception {
        db.execute("""
                CREATE TABLE fm_api_request (
                    OID VARCHAR PRIMARY KEY, TENANT_ID VARCHAR, API_REQUEST_ID VARCHAR,
                    CLIENT_ID VARCHAR, KEY_ID VARCHAR, IDEMPOTENCY_KEY_HASH VARCHAR, PAYLOAD_HASH VARCHAR,
                    PROCESS_DEF_ID VARCHAR, PROCESS_VERSION_NO INT, FORM_ID VARCHAR, FORM_VERSION_NO INT,
                    FORM_SCHEMA_HASH VARCHAR, INITIATOR_ACCOUNT VARCHAR, APPLICANT_ACCOUNT VARCHAR,
                    APPLICANT_ORG_UNIT_ID VARCHAR, SOURCE_SYSTEM VARCHAR, SOURCE_DOCUMENT_TYPE VARCHAR,
                    SOURCE_DOCUMENT_NO VARCHAR, PROCESS_INSTANCE_ID VARCHAR, FLOWABLE_PROCESS_INSTANCE_ID VARCHAR,
                    BUSINESS_KEY VARCHAR, DOCUMENT_NUMBER VARCHAR, FORM_DATA_ID VARCHAR, REQUEST_STATUS VARCHAR,
                    RESULT_CODE VARCHAR, SAFE_ERROR_MESSAGE VARCHAR, COMPLETED_AT TIMESTAMP(3), LOCK_VERSION INT,
                    CUSERID VARCHAR, CDATE TIMESTAMP(3), UUSERID VARCHAR, UDATE TIMESTAMP(3),
                    UNIQUE (TENANT_ID, CLIENT_ID, IDEMPOTENCY_KEY_HASH))
                """);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setMapperLocations(new ClassPathResource("org/qifu/core/mapper/DB1Config.xml"),
                new ClassPathResource("org/qifu/fm/mapper/FmApiRequestMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        return new FmApiRequestServiceImpl(session.getMapper(FmApiRequestMapper.class));
    }

    @Test
    void payloadConflictDoesNotOverwriteOriginalOrBlockAnotherClient() throws Exception {
        try (var source = new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MariaDB", true)) {
            var db = new JdbcTemplate(source);
            var submit = service(createLedger(source, db), new DataSourceTransactionManager(source));
            var controller = new FmExternalRequestController(submit, mock(FmExternalRequestStatusService.class));
            when(runtime.submitAs(any(), eq("starter")))
                    .thenReturn(result(new FmProcessSubmitView("A", "doc-A", "data-A", "instance-A", "RUNNING")))
                    .thenReturn(result(new FmProcessSubmitView("B", "doc-B", "data-B", "instance-B", "RUNNING")));
            var firstClient = FmExternalApiContext.requireScope("runtime.request.submit");
            var first = submit.submit(OffsetDateTime.now(), request(), "shared-key");
            assertFalse(first.idempotentReplay());
            var changed = new FmExternalRequestSubmitRequest("process", 1, "form", 1, "hash",
                    Map.of("amount", 20), "starter", "applicant", null, null, null);
            var conflict = controller.submit("shared-key", new FmExternalRequest<>(OffsetDateTime.now(), changed),
                    mock(jakarta.servlet.http.HttpServletRequest.class));
            assertEquals(409, conflict.getStatusCode().value());
            assertFalse(conflict.getBody().success());
            assertNull(conflict.getBody().data());
            assertEquals("IDEMPOTENCY_PAYLOAD_MISMATCH", conflict.getBody().error().code());
            assertTrue(conflict.getBody().error().message().contains("different payload"));
            assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM fm_api_request", Integer.class));
            verify(runtime).submitAs(any(), eq("starter"));

            FmExternalApiContext.set(new FmExternalApiPrincipal("tenant", "client-b", "CLIENT-B",
                    "key-b", Set.of("runtime.request.submit"), Set.of("process"),
                    Set.of("starter"), 60, 1000, "192.0.2.1"));
            var second = submit.submit(OffsetDateTime.now(), request(), "shared-key");
            assertFalse(second.idempotentReplay());
            assertEquals("doc-B", second.documentNumber());
            var replayB = submit.submit(OffsetDateTime.now(), request(), "shared-key");
            assertTrue(replayB.idempotentReplay());
            assertEquals("instance-B", replayB.processInstanceId());
            FmExternalApiContext.set(firstClient);
            var replayA = submit.submit(OffsetDateTime.now(), request(), "shared-key");
            assertTrue(replayA.idempotentReplay());
            assertEquals("instance-A", replayA.processInstanceId());
            assertEquals("doc-A", replayA.documentNumber());
            assertEquals(List.of("doc-A", "doc-B"), db.queryForList(
                    "SELECT DOCUMENT_NUMBER FROM fm_api_request WHERE REQUEST_STATUS='SUCCEEDED' ORDER BY CLIENT_ID",
                    String.class));
            assertEquals(1, db.queryForObject(
                    "SELECT COUNT(DISTINCT IDEMPOTENCY_KEY_HASH) FROM fm_api_request", Integer.class));
            var commands = ArgumentCaptor.forClass(FmProcessSubmitCommand.class);
            verify(runtime, times(2)).submitAs(commands.capture(), eq("starter"));
            assertNotEquals(commands.getAllValues().get(0).idempotencyKey(),
                    commands.getAllValues().get(1).idempotencyKey());
        }
    }

    private FmExternalRequestSubmitService service() throws ServiceException {
        return service(requests, transactions);
    }

    private FmExternalRequestSubmitService service(IFmApiRequestService requests,
            PlatformTransactionManager transactions) throws ServiceException {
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

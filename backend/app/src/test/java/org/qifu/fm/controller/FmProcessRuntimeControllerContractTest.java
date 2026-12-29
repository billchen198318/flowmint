package org.qifu.fm.controller;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.flowable.common.engine.api.FlowableOptimisticLockingException;
import org.qifu.base.exception.ServiceException;
import org.qifu.fm.logic.IFmRequestTrackingLogicService;
import org.qifu.fm.logic.IFmProcessRuntimeLogicService;
import org.qifu.fm.logic.IFmTaskRuntimeLogicService;
import org.springframework.dao.DataAccessResourceFailureException;
import org.qifu.fm.dto.command.FmProcessSubmitRequest;
import org.qifu.fm.dto.command.FmRequestCancelRequest;
import org.qifu.fm.dto.command.FmRequestWithdrawRequest;
import org.qifu.fm.dto.command.FmTaskActionRequest;
import org.qifu.fm.dto.command.FmTaskAddSignRequest;
import org.qifu.fm.dto.command.FmTaskTransferRequest;
import org.qifu.fm.dto.command.FmTaskDelegationRequest;
import org.qifu.fm.dto.command.FmTaskResolveRequest;
import org.qifu.fm.dto.command.FmParallelAddSignCancelRequest;
import org.qifu.fm.dto.command.FmParallelAddSignCompleteRequest;
import org.qifu.fm.dto.command.FmParallelAddSignStartRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

class FmProcessRuntimeControllerContractTest {

	@Test
	void terminationHidesEngineConflictsAndPreservesBusinessMessages() throws Exception {
		var tracking = mock(IFmRequestTrackingLogicService.class);
		var controller = new FmProcessRuntimeController(null, null, tracking, null);
		when(tracking.withdraw("A01", "P", "test"))
				.thenThrow(new FlowableOptimisticLockingException("Execution[ id 'internal' ]"))
				.thenThrow(new ServiceException("只有申請人可以撤回申請"));
		when(tracking.cancel("A01", "P", "test"))
				.thenThrow(new DataAccessResourceFailureException("internal SQL"));
		var request = new FmRequestWithdrawRequest("P", "test");
		assertEquals("撤回失敗，請重新整理確認流程狀態，若仍在進行中請再試一次",
				controller.withdraw("A01", request).getBody().getMessage());
		assertEquals("只有申請人可以撤回申請", controller.withdraw("A01", request).getBody().getMessage());
		assertEquals("取消失敗，請重新整理確認流程狀態，若仍在進行中請再試一次",
				controller.cancel("A01", new FmRequestCancelRequest("P", "test")).getBody().getMessage());
	}

	@Test
	void taskActionHidesDatabaseDetails() throws Exception {
		var tasks = mock(IFmTaskRuntimeLogicService.class);
		var request = mock(FmTaskActionRequest.class);
		when(tasks.action("A01", request)).thenThrow(new DataAccessResourceFailureException(
				"TbSysMailHelperMapper.xml duplicate key"));
		var controller = new FmProcessRuntimeController(null, tasks, null, null);
		assertEquals("簽核失敗，請稍後再試", controller.action("A01", request).getBody().getMessage());
	}

	@Test
	void submitHidesDatabaseDetails() throws Exception {
		var runtime = mock(IFmProcessRuntimeLogicService.class);
		when(runtime.submit(any())).thenThrow(new DataAccessResourceFailureException(
				"FmDocumentSequenceMapper.xml SELECT ... FOR UPDATE"));
		var controller = new FmProcessRuntimeController(runtime, null, null, null);
		var request = new FmProcessSubmitRequest("PR", "PR", 1, "tester", java.util.Map.of(), null, 1);
		var body = controller.submit("A01", "submit-test", request).getBody();
		assertEquals("送單失敗，請稍後再試", body.getMessage());
	}

	@Test
	void exposesOnlyRequiredRuntimeEndpoints() {
		RequestMapping root = FmProcessRuntimeController.class
				.getAnnotation(RequestMapping.class);
		assertNotNull(root);
		assertArrayEquals(new String[] { "/api/fm/requests" }, root.value());

		Set<String> paths = Arrays.stream(FmProcessRuntimeController.class
				.getDeclaredMethods())
				.map(method -> method.getAnnotation(PostMapping.class))
				.filter(annotation -> annotation != null)
				.flatMap(annotation -> Arrays.stream(annotation.value()))
				.collect(Collectors.toSet());
		assertEquals(Set.of(
				"/start/tenants",
				"/start/applicants",
				"/start/catalog",
				"/start/load",
				"/tasks/inbox",
				"/tasks/load",
				"/tasks/action",
				"/tasks/add-sign",
				"/tasks/add-sign-options",
				"/tasks/complete-add-sign",
				"/tasks/transfer",
				"/tasks/transfer-options",
				"/tasks/delegate",
				"/tasks/resolve",
				"/tasks/parallel-add-sign-options",
				"/tasks/start-parallel-add-sign",
				"/tasks/complete-parallel-add-sign",
				"/tasks/cancel-parallel-add-sign",
				"/tasks/parallel-add-sign-detail",
				"/mine",
				"/mine/cancel",
				"/mine/diagram",
				"/mine/load",
				"/mine/withdraw",
				"/submit"), paths);
		assertFalse(paths.stream().anyMatch(path -> path.contains("delete")));
	}

	@Test
	void parallelAddSignBodiesCannotOverrideTenantOrActor() {
		for (Class<?> type : List.of(
				FmParallelAddSignStartRequest.class,
				FmParallelAddSignCompleteRequest.class,
				FmParallelAddSignCancelRequest.class)) {
			Set<String> components = Arrays.stream(type.getRecordComponents())
					.map(component -> component.getName())
					.collect(Collectors.toSet());
			assertFalse(components.contains("tenantId"));
			assertFalse(components.contains("actorAccount"));
		}
	}

	@Test
	void submitBodyCannotOverrideTenantOrInitiator() {
		Set<String> components = Arrays.stream(FmProcessSubmitRequest.class
				.getRecordComponents())
				.map(component -> component.getName())
				.collect(Collectors.toSet());
		assertFalse(components.contains("tenantId"));
		assertFalse(components.contains("initiatorAccount"));
	}

	@Test
	void submitRequiresTenantAndIdempotencyHeaders() throws Exception {
		Method method = Arrays.stream(FmProcessRuntimeController.class
				.getDeclaredMethods())
				.filter(value -> value.getName().equals("submit"))
				.findFirst().orElseThrow();
		Set<String> headers = Arrays.stream(method.getParameterAnnotations())
				.flatMap(Arrays::stream)
				.filter(annotation -> annotation.annotationType().getName()
						.endsWith("RequestHeader"))
				.map(annotation -> (org.springframework.web.bind.annotation.RequestHeader)
						annotation)
				.map(org.springframework.web.bind.annotation.RequestHeader::value)
				.collect(Collectors.toSet());
		assertEquals(Set.of("X-FlowMint-Tenant", "Idempotency-Key"), headers);
	}

	@Test
	void taskActionSupportsValidatedFormResubmission() {
		Set<String> components = Arrays.stream(FmTaskActionRequest.class
				.getRecordComponents())
				.map(component -> component.getName())
				.collect(Collectors.toSet());
		assertEquals(Set.of("taskId", "actionType", "comment", "reason",
				"targetTaskDefKey", "formRevisionNo", "formData", "uploadSessionId"), components);
	}

	@Test
	void withdrawBodyCannotOverrideTenantOrActor() {
		Set<String> components = Arrays.stream(FmRequestWithdrawRequest.class
				.getRecordComponents())
				.map(component -> component.getName())
				.collect(Collectors.toSet());
		assertEquals(Set.of("processInstanceId", "reason"), components);
	}

	@Test
	void cancelBodyCannotOverrideTenantOrActor() {
		Set<String> components = Arrays.stream(FmRequestCancelRequest.class
				.getRecordComponents())
				.map(component -> component.getName())
				.collect(Collectors.toSet());
		assertEquals(Set.of("processInstanceId", "reason"), components);
	}

	@Test
	void transferBodyCannotOverrideTenantOrActor() {
		Set<String> components = Arrays.stream(FmTaskTransferRequest.class
				.getRecordComponents())
				.map(component -> component.getName())
				.collect(Collectors.toSet());
		assertEquals(Set.of("taskId", "targetAccount", "comment", "reason"),
				components);
	}

	@Test
	void delegationBodiesCannotOverrideTenantOrActor() {
		Set<String> delegateComponents = Arrays.stream(FmTaskDelegationRequest.class
				.getRecordComponents()).map(component -> component.getName())
				.collect(Collectors.toSet());
		Set<String> resolveComponents = Arrays.stream(FmTaskResolveRequest.class
				.getRecordComponents()).map(component -> component.getName())
				.collect(Collectors.toSet());
		assertEquals(Set.of("taskId", "delegationId", "comment", "reason"),
				delegateComponents);
		assertEquals(Set.of("taskId", "comment"), resolveComponents);
	}

	@Test
	void addSignBodyCannotOverrideTenantOrActor() {
		Set<String> components = Arrays.stream(FmTaskAddSignRequest.class
				.getRecordComponents()).map(component -> component.getName())
				.collect(Collectors.toSet());
		assertEquals(Set.of("taskId", "targetAccount", "comment", "reason"),
				components);
	}
}

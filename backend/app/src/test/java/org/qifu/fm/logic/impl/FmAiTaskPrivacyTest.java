package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.model.User;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.domain.ai.FmAiAccessLedger;
import org.qifu.fm.domain.ai.FmAiAnalysisRequest;
import org.qifu.fm.domain.ai.FmAiAnalysisResponse;
import org.qifu.fm.domain.ai.FmAiApiKeyCipher;
import org.qifu.fm.domain.ai.FmAiContentHashService;
import org.qifu.fm.domain.ai.FmAiContextBuilder;
import org.qifu.fm.domain.ai.FmAiProviderClient;
import org.qifu.fm.domain.ai.FmAiProviderClientRegistry;
import org.qifu.fm.dto.command.FmAiAnalysisCommand;
import org.qifu.fm.dto.view.FmTaskDetailView;
import org.qifu.fm.dto.view.FmTaskInboxView;
import org.qifu.fm.entity.FmAiAnalysis;
import org.qifu.fm.entity.FmAiAnalysisAccess;
import org.qifu.fm.entity.FmAiProvider;
import org.qifu.fm.entity.FmFormData;
import org.qifu.fm.entity.FmProcessInstance;
import org.qifu.fm.logic.IFmTaskRuntimeLogicService;
import org.qifu.fm.service.IFmAiAnalysisAccessService;
import org.qifu.fm.service.IFmAiAnalysisService;
import org.qifu.fm.service.IFmAiProviderService;
import org.qifu.fm.service.IFmFormDataService;
import org.qifu.fm.service.IFmProcessInstanceService;

import tools.jackson.databind.ObjectMapper;

class FmAiTaskPrivacyTest {
	@Test
	void absentOrInvalidPolicyCannotExposeFields() throws Exception {
		var detail = mock(FmTaskDetailView.class);
		when(detail.task()).thenReturn(mock(FmTaskInboxView.class));
		when(detail.schemaContent()).thenReturn("""
				{"components":[{"type":"textfield","key":"amount"}]}
				""");
		when(detail.formData()).thenReturn(Map.of("amount", "PRIVATE"));
		var builder = new FmAiContextBuilder(new ObjectMapper());
		assertTrue(builder.build(detail).path("form").isEmpty());
		when(detail.fieldPolicy()).thenReturn("""
				{"default":"NONE","fields":{}}
				""");
		assertTrue(builder.build(detail).path("form").isEmpty());
		when(detail.fieldPolicy()).thenReturn("invalid");
		assertThrows(ServiceException.class, () -> builder.build(detail));
	}

	private static <T> DefaultResult<T> result(T value) {
		DefaultResult<T> result = new DefaultResult<>();
		result.setValue(value);
		return result;
	}

	@Test
	void onlyAuthorizedFieldsReachEchoProviderResultAndAudit() throws Exception {
		var mapper = new ObjectMapper();
		var tasks = mock(IFmTaskRuntimeLogicService.class);
		var detail = mock(FmTaskDetailView.class);
		when(tasks.load("TENANT", "TASK")).thenReturn(result(detail));
		when(detail.task()).thenReturn(new FmTaskInboxView("TASK", "key", "Task", "process",
				"business", "number", "Process", "applicant", null, null, false));
		when(detail.schemaContent()).thenReturn("""
				{"components":[{"type":"textfield","key":"salary"},
				 {"type":"file","key":"receipt"},
				 {"type":"container","key":"contact","components":[{"type":"textfield","key":"phone"}]},
				 {"type":"datagrid","key":"items","components":[
				  {"type":"textfield","key":"name"},{"type":"textfield","key":"cost"}]}]}
				""");
		when(detail.fieldPolicy()).thenReturn("""
				{"default":"READ","fields":{"salary":"HIDDEN","phone":"NONE",
				 "items[].name":"EDIT","items[].cost":"NONE"}}
				""");
		when(detail.formData()).thenReturn(Map.of("salary","PRIVATE-pay","receipt",List.of("PRIVATE-file"),
				"contact",Map.of("phone","PRIVATE-phone"),
				"items",List.of(Map.of("name","visible","cost","PRIVATE-cost"))));
		var processes = mock(IFmProcessInstanceService.class);
		var forms = mock(IFmFormDataService.class);
		var providers = mock(IFmAiProviderService.class);
		var analyses = mock(IFmAiAnalysisService.class);
		var access = mock(IFmAiAnalysisAccessService.class);
		when(processes.selectListByParams(anyMap())).thenReturn(result(List.of(new FmProcessInstance())));
		when(forms.selectListByParams(anyMap())).thenReturn(result(List.of(new FmFormData())));
		var provider = new FmAiProvider();
		provider.setProviderType("LOCAL");
		provider.setProviderCode("LOCAL");
		provider.setApiKeyContent("PRIVATE-key");
		when(providers.selectListByParams(anyMap())).thenReturn(result(List.of(provider)));
		var client = mock(FmAiProviderClient.class);
		when(client.providerType()).thenReturn("LOCAL");
		when(client.analyze(any(), any())).thenAnswer(call -> new FmAiAnalysisResponse(
				call.<FmAiAnalysisRequest>getArgument(1).context(), 1, 1, "local"));
		var logic = new FmAiTaskRuntimeLogicServiceImpl(tasks, providers, processes, forms,
				analyses, new FmAiContextBuilder(mapper), new FmAiContentHashService(mapper),
				mock(FmAiApiKeyCipher.class), new FmAiProviderClientRegistry(List.of(client)),
				new FmAiAccessLedger(access), mapper);
		User user = mock(User.class);
		when(user.getUsername()).thenReturn("actor");
		try (var users = mockStatic(UserUtils.class)) {
			users.when(UserUtils::getCurrentUser).thenReturn(user);
			var command = new FmAiAnalysisCommand("TASK", "LOCAL", false);
			var view = logic.analyze("TENANT", command).getValue();
			var request = ArgumentCaptor.forClass(FmAiAnalysisRequest.class);
			verify(client).analyze(any(), request.capture());
			var saved = ArgumentCaptor.forClass(FmAiAnalysis.class);
			verify(analyses).complete(saved.capture());
			for (var value : List.of(request.getValue(), view, saved.getValue())) {
				String json = mapper.writeValueAsString(value);
				assertTrue(json.contains("visible"));
				assertFalse(json.contains("PRIVATE"));
			}
			var events = ArgumentCaptor.forClass(FmAiAnalysisAccess.class);
			verify(access, times(3)).insert(events.capture());
			assertEquals(List.of("CLICK", "START", "SUCCEEDED"),
					events.getAllValues().stream().map(FmAiAnalysisAccess::getAccessType).toList());
			String audit = mapper.writeValueAsString(events.getAllValues());
			assertFalse(audit.contains("PRIVATE") || audit.contains("visible"));
			provider.setApiKeyContent("");
			assertThrows(ServiceException.class, () -> logic.analyze("TENANT", command));
			verify(client, times(1)).analyze(any(), any());
		}
	}
}

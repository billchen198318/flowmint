package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Date;
import java.util.List;
import java.util.Map;

import org.flowable.engine.runtime.ProcessInstance;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.fm.dto.command.FmProcessSubmitCommand;
import org.qifu.fm.entity.FmEmployeeOrgAssignment;
import org.qifu.fm.entity.FmFormData;
import org.qifu.fm.entity.FmFormDef;
import org.qifu.fm.entity.FmFormVersion;
import org.qifu.fm.entity.FmProcessInstance;
import org.qifu.fm.entity.FmProcessVersion;
import org.qifu.fm.service.IFmFormDataService;
import org.qifu.fm.service.IFmFormDefService;
import org.qifu.fm.service.IFmFormVersionService;
import org.qifu.fm.service.IFmProcessInstanceService;
import org.springframework.test.util.ReflectionTestUtils;

class FmProcessRuntimeFormStatusTest {

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void initialStatusReflectsSynchronousCompletion(boolean ended) throws Exception {
        var forms = mock(IFmFormDataService.class);
        var processes = mock(IFmProcessInstanceService.class);
        var logic = new FmProcessRuntimeLogicServiceImpl(
                null, null, null, null, null, null, null, null, forms, processes,
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null);
        var engine = mock(ProcessInstance.class);
        when(engine.isEnded()).thenReturn(ended);
        when(engine.getId()).thenReturn("instance");
        var form = new FmFormData();
        form.setDataStatus("SUBMITTED");
        var command = new FmProcessSubmitCommand("tenant", "process", "form", 1,
                "key", "owner", Map.of(), null, 1);
        FmProcessInstance row = ReflectionTestUtils.invokeMethod(logic, "insertProcessInstance",
                command, new FmProcessVersion(), new FmEmployeeOrgAssignment(), form, engine,
                "business", "number", "starter", new Date());
        verify(processes).insert(row);
        assertEquals(ended ? "COMPLETED" : "RUNNING", row.getInstanceStatus());
        assertEquals(ended, row.getEndDate() != null);
        assertEquals(ended ? "COMPLETED" : "SUBMITTED", form.getDataStatus());
        if (ended) {
            verify(forms).update(form);
            assertEquals("starter", form.getUuserid());
            assertEquals(row.getEndDate(), form.getUdate());
        } else {
            verifyNoInteractions(forms);
        }
    }

    @Test
    void draftKeepsPublishedVersionStartableAndInactiveDoesNot() throws Exception {
        IFmFormDefService forms = mock(IFmFormDefService.class);
        FmProcessRuntimeLogicServiceImpl logic = new FmProcessRuntimeLogicServiceImpl(
                null, null, null, null, forms, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null);
        FmFormDef draft = form("DRAFT");
        when(forms.selectListByParams(anyMap())).thenAnswer(call -> {
            Map<?, ?> parameters = call.getArgument(0);
            return result(parameters.containsKey("status") ? List.of() : List.of(draft));
        });

        FmFormDef found = ReflectionTestUtils.invokeMethod(
                logic, "activeFormDef", "tenant", "form");
        assertEquals("form", found.getFormId());

        when(forms.selectListByParams(anyMap())).thenReturn(result(List.of(form("INACTIVE"))));
        assertThrows(ServiceException.class,
                () -> ReflectionTestUtils.invokeMethod(
                        logic, "activeFormDef", "tenant", "form"));
    }

    @Test
    void retiredFormVersionRemainsAvailableToBoundPublishedProcess() throws Exception {
        IFmFormVersionService versions = mock(IFmFormVersionService.class);
        FmProcessRuntimeLogicServiceImpl logic = new FmProcessRuntimeLogicServiceImpl(
                null, null, null, versions, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null);
        FmFormVersion retired = new FmFormVersion();
        retired.setVersionStatus("RETIRED");
        when(versions.selectListByParams(anyMap())).thenAnswer(call -> {
            Map<?, ?> parameters = call.getArgument(0);
            return result(parameters.containsKey("versionStatus")
                    ? List.of() : List.of(retired));
        });

        FmFormVersion found = ReflectionTestUtils.invokeMethod(
                logic, "publishedFormVersion", "tenant", "form", 1);
        assertEquals("RETIRED", found.getVersionStatus());

        retired.setVersionStatus("DRAFT");
        assertThrows(ServiceException.class,
                () -> ReflectionTestUtils.invokeMethod(
                        logic, "publishedFormVersion", "tenant", "form", 1));
    }

    private static FmFormDef form(String status) {
        FmFormDef form = new FmFormDef();
        form.setFormId("form");
        form.setStatus(status);
        return form;
    }

    private static <T> DefaultResult<T> result(T value) {
        DefaultResult<T> result = new DefaultResult<>();
        result.setValue(value);
        return result;
    }
}

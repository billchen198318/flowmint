package org.qifu.fm.domain.externalapi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.qifu.base.model.DefaultResult;
import org.qifu.fm.dto.external.FmExternalFormTemplateRequest;
import org.qifu.fm.dto.external.FmExternalProcessFormsRequest;
import org.qifu.fm.entity.FmFormDef;
import org.qifu.fm.entity.FmFormVersion;
import org.qifu.fm.entity.FmProcessDef;
import org.qifu.fm.entity.FmProcessVersion;
import org.qifu.fm.entity.FmTaskFormRule;
import org.qifu.fm.service.IFmFormDefService;
import org.qifu.fm.service.IFmFormVersionService;
import org.qifu.fm.service.IFmProcessDefService;
import org.qifu.fm.service.IFmProcessVersionService;
import org.qifu.fm.service.IFmTaskFormRuleService;

import tools.jackson.databind.ObjectMapper;

class FmExternalDesignQueryServiceTest {
    private final IFmProcessDefService processes = mock(IFmProcessDefService.class);
    private final IFmProcessVersionService versions = mock(IFmProcessVersionService.class);
    private final IFmTaskFormRuleService rules = mock(IFmTaskFormRuleService.class);
    private final IFmFormDefService forms = mock(IFmFormDefService.class);
    private final IFmFormVersionService schemas = mock(IFmFormVersionService.class);
    private final FmExternalDesignQueryService service = new FmExternalDesignQueryService(
            processes, versions, rules, forms, schemas, new ObjectMapper());
    private final FmProcessDef process = new FmProcessDef();
    private final FmFormDef form = new FmFormDef();

    @BeforeEach
    void setup() throws Exception {
        FmExternalApiContext.set(new FmExternalApiPrincipal("T", "client", "code", "key",
                Set.of("design.process.read", "design.form.read"), Set.of("P"), Set.of(), 1, 1, "local"));
        process.setProcessDefId("P");
        process.setStatus("PUBLISHED");
        process.setCurrentVersionNo(1);
        form.setFormId("F");
        form.setStatus("PUBLISHED");
        form.setCurrentVersionNo(1);
        var published = new FmProcessVersion();
        published.setVersionStatus("PUBLISHED");
        published.setVersionNo(1);
        var schema = new FmFormVersion();
        schema.setVersionStatus("PUBLISHED");
        schema.setVersionNo(1);
        schema.setSchemaContent("{\"components\":[]}");
        when(processes.selectListByParams(anyMap())).thenAnswer(call ->
                rows(call.getArgument(0), process.getStatus(), null, process));
        when(forms.selectListByParams(anyMap())).thenAnswer(call -> {
            Map<String, Object> query = call.getArgument(0);
            var definition = new FmFormDef();
            definition.setFormId((String) query.get("formId"));
            definition.setStatus(form.getStatus());
            definition.setCurrentVersionNo(form.getCurrentVersionNo());
            return rows(query, definition.getStatus(), null, definition);
        });
        when(versions.selectListByParams(anyMap())).thenAnswer(call ->
                rows(call.getArgument(0), "PUBLISHED", 1, published));
        when(schemas.selectListByParams(anyMap())).thenAnswer(call ->
                rows(call.getArgument(0), "PUBLISHED", 1, schema));
        when(rules.findByVersion("T", "P", 1)).thenReturn(List.of(rule("F", false)));
    }

    @AfterEach
    void clear() {
        FmExternalApiContext.clear();
    }

    @Test
    void draftWithoutPublishedVersionDoesNotExposeBindingsOrSchema() throws Exception {
        process.setStatus("DRAFT");
        doAnswer(call -> rows(call.getArgument(0), "DRAFT", 1, new FmProcessVersion()))
                .when(versions).selectListByParams(anyMap());
        assertNull(service.processForms(new FmExternalProcessFormsRequest("P", null)));
        assertNull(service.formTemplate(new FmExternalFormTemplateRequest("F", null)));
    }

    @Test
    void draftFormVersionIsNeverReturnedEvenWhenExplicitlyRequested() throws Exception {
        form.setStatus("DRAFT");
        doAnswer(call -> rows(call.getArgument(0), "DRAFT", 1, new FmFormVersion()))
                .when(schemas).selectListByParams(anyMap());
        assertNull(service.formTemplate(new FmExternalFormTemplateRequest("F", 1)));
        assertEquals(0, service.processForms(new FmExternalProcessFormsRequest("P", null)).forms().size());
    }

    @Test
    void explicitlyBoundRetiredFormIsVisibleOnlyToItsPublishedProcess() throws Exception {
        var retired = new FmFormVersion();
        retired.setVersionNo(1);
        retired.setVersionStatus("RETIRED");
        retired.setSchemaContent("{\"components\":[]}");
        doAnswer(call -> rows(call.getArgument(0), "RETIRED", 1, retired))
                .when(schemas).selectListByParams(anyMap());
        var bindings = service.processForms(new FmExternalProcessFormsRequest("P", 1));
        assertEquals(1, bindings.forms().size());
        assertNotNull(service.formTemplate(new FmExternalFormTemplateRequest("F", 1)));
        assertNull(service.formTemplate(new FmExternalFormTemplateRequest("F", null)));
        when(rules.findByVersion("T", "P", 1)).thenReturn(List.of(rule("G", false)));
        assertNull(service.formTemplate(new FmExternalFormTemplateRequest("F", 1)));
    }

    @Test
    void newProcessDraftKeepsPublishedBindingsAndTemplateVisible() throws Exception {
        process.setStatus("DRAFT");
        process.setCurrentVersionNo(2);
        var result = service.processForms(new FmExternalProcessFormsRequest("P", null));
        assertNotNull(result);
        assertEquals(1, result.versionNo());
        assertEquals(List.of("START", "USER_TASK"), result.forms().getFirst().bindingUsage());
        assertNotNull(service.formTemplate(new FmExternalFormTemplateRequest("F", null)));
        assertNull(service.processForms(new FmExternalProcessFormsRequest("P", 2)));
    }

    @Test
    void newFormDraftDoesNotHidePublishedTemplate() throws Exception {
        form.setStatus("DRAFT");
        form.setCurrentVersionNo(2);
        var result = service.formTemplate(new FmExternalFormTemplateRequest("F", null));
        assertNotNull(result);
        assertEquals(1, result.versionNo());
        assertNull(service.formTemplate(new FmExternalFormTemplateRequest("F", 2)));
        assertEquals(1, service.processForms(new FmExternalProcessFormsRequest("P", 1)).forms().size());
    }

    @Test
    void onlyStartBindingAdvertisesStartUsage() throws Exception {
        when(rules.findByVersion("T", "P", 1)).thenReturn(List.of(rule("F", true), rule("G", false)));
        var result = service.processForms(new FmExternalProcessFormsRequest("P", null));
        assertEquals(2, result.forms().size());
        assertEquals(List.of("START", "USER_TASK"), result.forms().getFirst().bindingUsage());
        assertEquals(List.of("USER_TASK"), result.forms().getLast().bindingUsage());
    }

    @Test
    void inactiveAndUnlistedDefinitionsStayHidden() throws Exception {
        assertNull(service.processForms(new FmExternalProcessFormsRequest("other", null)));
        process.setStatus("INACTIVE");
        assertNull(service.processForms(new FmExternalProcessFormsRequest("P", null)));
        assertNull(service.formTemplate(new FmExternalFormTemplateRequest("F", null)));
        process.setStatus("PUBLISHED");
        form.setStatus("INACTIVE");
        assertNull(service.formTemplate(new FmExternalFormTemplateRequest("F", null)));
    }

    private FmTaskFormRule rule(String id, boolean start) {
        var rule = new FmTaskFormRule();
        rule.setTaskDefKey("task" + id);
        rule.setFormId(id);
        rule.setFormVersionNo(1);
        rule.setFieldPolicy("{\"startForm\":" + start + "}");
        return rule;
    }

    private <T> DefaultResult<List<T>> rows(Map<String, Object> query, String status, Integer no, T row) {
        assertEquals("T", query.get("tenantId"));
        var result = new DefaultResult<List<T>>();
        String key = no == null ? "status" : "versionStatus";
        boolean matches = status.equals(query.getOrDefault(key, status))
                && (no == null || no.equals(query.getOrDefault("versionNo", no)));
        result.setValue(matches ? List.of(row) : List.of());
        return result;
    }
}

package org.qifu.fm.domain.form;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;

import tools.jackson.databind.ObjectMapper;

class FmFormDesignValidatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final FmFormDesignValidator validator = new FmFormDesignValidator();

    @Test
    void acceptsUntypedTabPagesButChecksTheirFieldsAcrossTabs() throws Exception {
        String schema = """
                {"components":[{"type":"tabs","components":[
                  {"key":"tab1","components":[{"type":"number","key":"amount"}]},
                  {"key":"tab2","components":[{"type":"number","key":"fee"}]}
                ]}]}
                """;
        var ui = objectMapper.readTree("{}");
        assertDoesNotThrow(() -> validator.validate(objectMapper.readTree(schema), ui));
        for (String invalid : java.util.List.of(schema.replace("fee", "amount"),
                schema.replace("tabs", "panel"), schema.replace("\"type\":\"number\",", ""))) {
            assertThrows(ServiceException.class, () -> validator.validate(objectMapper.readTree(invalid), ui));
        }
    }

    @Test
    void publishingChecksBothConditionFormatsAgainstCurrentNestedKeys() throws Exception {
        String schema = """
                {"display":"form","components":[
                  {"type":"columns","columns":[{"components":[
                    {"type":"textfield","key":"detail","conditional":{"when":"items.sku","eq":"yes","show":true}},
                    {"type":"textfield","key":"fee","conditional":{"show":true,"conjunction":"all",
                      "conditions":[{"component":"items.sku"},{"component":"profile.city"}]}}
                  ]}]},
                  {"type":"datagrid","key":"items","components":[{"type":"textfield","key":"sku"}]},
                  {"type":"container","key":"profile","components":[{"type":"textfield","key":"city"}]}
                ]}
                """;
        assertDoesNotThrow(() -> validator.validateRuntimeSchema(objectMapper.readTree(schema)));
        for (String invalid : java.util.List.of(schema.replace("\"when\":\"items.sku\"", "\"when\":\"oldKey\""),
                schema.replace("\"city\"", "\"town\""), schema.replace("profile.city", "items.city"))) {
            var draft = objectMapper.readTree(invalid);
            assertDoesNotThrow(() -> validator.validate(draft, objectMapper.readTree("{}")));
            assertThrows(ServiceException.class, () -> validator.validateRuntimeSchema(draft));
        }
    }

    @Test
    void runtimePublishingAcceptsOnlyFormioSchema() throws Exception {
        assertDoesNotThrow(() -> validator.validateRuntimeSchema(objectMapper.readTree(
                "{\"display\":\"form\",\"components\":[]}")));
        assertThrows(ServiceException.class, () -> validator.validateRuntimeSchema(
                objectMapper.readTree("{\"type\":\"object\",\"properties\":{}}")));
    }

    @Test
    void acceptsValidNestedFormAndBinding() throws Exception {
        var schema = objectMapper.readTree("""
                {"display":"form","components":[
                  {"type":"textfield","key":"subject"},
                  {"type":"panel","key":"panel","input":false,"components":[
                    {"type":"textfield","key":"actionStatus"}
                  ]},
                  {"type":"button","key":"lookup","action":"event","event":"lookupVendor"}
                ]}
                """);
        var uiSchema = objectMapper.readTree("""
                {"engine":"FORMIO","dataActions":[{
                  "bindingId":"binding-1","event":"lookupVendor","actionCode":"VENDOR_LOOKUP",
                  "requestMapping":{"subject":"submission.subject"},
                  "responseMapping":{"status":"subject"},"statusTarget":"actionStatus"
                }]}
                """);

        assertDoesNotThrow(() -> validator.validate(schema, uiSchema));
    }

    @Test
    void runtimePublishingRejectsUnsupportedCustomValidation() throws Exception {
        var custom = objectMapper.readTree("""
                {"display":"form","components":[{"type":"textfield","key":"name",
                  "validate":{"custom":"valid = input === 'ok'"}}]}
                """);
        var jsonLogic = objectMapper.readTree("""
                {"display":"form","components":[{"type":"panel","key":"group",
                  "input":false,"components":[{"type":"textfield","key":"name",
                  "validate":{"json":{"==":[{"var":"data.name"},"ok"]}}}]}]}
                """);
        var empty = objectMapper.readTree("""
                {"display":"form","components":[{"type":"textfield","key":"name",
                  "validate":{"custom":"","json":""}}]}
                """);

        assertThrows(ServiceException.class, () -> validator.validateRuntimeSchema(custom));
        assertThrows(ServiceException.class, () -> validator.validateRuntimeSchema(jsonLogic));
        assertDoesNotThrow(() -> validator.validateRuntimeSchema(empty));
    }

    @Test
    void runtimePublishingRejectsInvalidAttachmentFileTypes() throws Exception {
        var invalid = objectMapper.readTree("""
                {"display":"form","components":[{"type":"file","key":"receipt",
                  "fileTypes":[{"label":"Executable","value":".exe"}]}]}
                """);
        var mixed = objectMapper.readTree("""
                {"display":"form","components":[{"type":"file","key":"receipt",
                  "fileTypes":[{"label":"Mixed","value":".pdf,.exe"}]}]}
                """);
        var valid = objectMapper.readTree("""
                {"display":"form","components":[{"type":"file","key":"receipt",
                  "fileTypes":[{"label":"Documents","value":".pdf,.docx"}]}]}
                """);
        assertThrows(ServiceException.class, () -> validator.validateRuntimeSchema(invalid));
        assertThrows(ServiceException.class, () -> validator.validateRuntimeSchema(mixed));
        assertDoesNotThrow(() -> validator.validateRuntimeSchema(valid));
    }

    @Test
    void runtimePublishingRejectsAttachmentSizeAboveStorageLimit() throws Exception {
        var tooLarge = objectMapper.readTree("""
                {"display":"form","components":[{"type":"file","key":"receipt",
                  "fileMaxSize":"10MB"}]}
                """);
        var atLimit = objectMapper.readTree("""
                {"display":"form","components":[{"type":"file","key":"receipt",
                  "fileMaxSize":"8MB"}]}
                """);
        assertThrows(ServiceException.class, () -> validator.validateRuntimeSchema(tooLarge));
        assertDoesNotThrow(() -> validator.validateRuntimeSchema(atLimit));
    }

    @Test
    void runtimePublishingRejectsMultipleFilesForSingleFileField() throws Exception {
        var schema = objectMapper.readTree("""
                {"display":"form","components":[{"type":"file","key":"receipt",
                  "multiple":false,"maxNumberOfFiles":2}]}
                """);
        assertThrows(ServiceException.class, () -> validator.validateRuntimeSchema(schema));
    }

    @Test
    void taskActionHookRejectsUnknownRequestSource() throws Exception {
        var schema = objectMapper.readTree("""
                {"display":"form","components":[{"type":"container","key":"details",
                  "components":[{"type":"textfield","key":"orderNo"}]}]}
                """);
        var valid = objectMapper.readTree("""
                [{"hookId":"hook","requestMapping":{"number":"form.details.orderNo",
                  "task":"context.taskId"}}]
                """);
        var wrongPrefix = objectMapper.readTree("""
                [{"hookId":"hook","requestMapping":{"number":"from.details.orderNo"}}]
                """);
        var missingField = objectMapper.readTree("""
                [{"hookId":"hook","requestMapping":{"number":"json:form.missing"}}]
                """);
        assertDoesNotThrow(() -> validator.validateTaskActionHookSources(schema, valid));
        assertThrows(ServiceException.class,
                () -> validator.validateTaskActionHookSources(schema, wrongPrefix));
        assertThrows(ServiceException.class,
                () -> validator.validateTaskActionHookSources(schema, missingField));
    }

    @Test
    void rejectsContainerChildMappedAsTopLevelField() throws Exception {
        var schema = objectMapper.readTree("""
                {"display":"form","components":[
                  {"type":"container","key":"details","components":[
                    {"type":"number","key":"amount"}]},
                  {"type":"button","key":"lookup","action":"event","event":"lookup"}
                ]}
                """);
        var wrongRequest = objectMapper.readTree("""
                {"dataActions":[{"bindingId":"b1","event":"lookup","actionCode":"LOOKUP",
                  "requestMapping":{"amount":"submission.amount"}}]}
                """);
        var wrongResponse = objectMapper.readTree("""
                {"dataActions":[{"bindingId":"b1","event":"lookup","actionCode":"LOOKUP",
                  "responseMapping":{"amount":"amount"}}]}
                """);
        var fullPath = objectMapper.readTree("""
                {"dataActions":[{"bindingId":"b1","event":"lookup","actionCode":"LOOKUP",
                  "requestMapping":{"amount":"submission.details.amount"},
                  "responseMapping":{"amount":"details.amount"}}]}
                """);

        assertThrows(ServiceException.class, () -> validator.validate(schema, wrongRequest));
        assertThrows(ServiceException.class, () -> validator.validate(schema, wrongResponse));
        assertDoesNotThrow(() -> validator.validate(schema, fullPath));
    }

    @Test
    void rejectsGridChildWithoutRowAddressing() throws Exception {
        var schema = objectMapper.readTree("""
                {"display":"form","components":[
                  {"type":"datagrid","key":"lines","components":[
                    {"type":"number","key":"amount"}]},
                  {"type":"button","key":"lookup","action":"event","event":"lookup"}
                ]}
                """);
        var uiSchema = objectMapper.readTree("""
                {"dataActions":[{"bindingId":"b1","event":"lookup","actionCode":"LOOKUP",
                  "requestMapping":{"amount":"submission.lines.amount"}}]}
                """);
        assertThrows(ServiceException.class, () -> validator.validate(schema, uiSchema));
    }

    @Test
    void rejectsDuplicateAndDangerousKeys() throws Exception {
        var duplicate = objectMapper.readTree("""
                {"components":[
                  {"type":"textfield","key":"amount"},
                  {"type":"number","key":"amount"}
                ]}
                """);
        var dangerous = objectMapper.readTree("""
                {"components":[{"type":"textfield","key":"__proto__"}]}
                """);

        assertThrows(ServiceException.class,
                () -> validator.validate(duplicate, objectMapper.createObjectNode()));
        assertThrows(ServiceException.class,
                () -> validator.validate(dangerous, objectMapper.createObjectNode()));
    }

    @Test
    void rejectsEmbeddedExecutableFormioConfiguration() throws Exception {
        var schema = objectMapper.readTree("""
                {"components":[{
                  "type":"number","key":"total","calculateValue":"value = data.price * 2"
                }]}
                """);

        assertThrows(ServiceException.class,
                () -> validator.validate(schema, objectMapper.createObjectNode()));
    }

    @Test
    void acceptsDisabledServerCalculationButRejectsEnabledServerCalculation() throws Exception {
        var disabled = objectMapper.readTree("""
                {"components":[{
                  "type":"number","key":"total","calculateServer":false
                }]}
                """);
        var enabled = objectMapper.readTree("""
                {"components":[{
                  "type":"number","key":"total","calculateServer":true
                }]}
                """);

        assertDoesNotThrow(
                () -> validator.validate(disabled, objectMapper.createObjectNode()));
        assertThrows(ServiceException.class,
                () -> validator.validate(enabled, objectMapper.createObjectNode()));
    }

    @Test
    void rejectsBindingToMissingEventOrField() throws Exception {
        var schema = objectMapper.readTree("""
                {"components":[
                  {"type":"textfield","key":"subject"},
                  {"type":"button","key":"lookup","action":"event","event":"lookupVendor"}
                ]}
                """);
        var missingEvent = objectMapper.readTree("""
                {"dataActions":[{
                  "bindingId":"b1","event":"deletedEvent","actionCode":"LOOKUP"
                }]}
                """);
        var missingField = objectMapper.readTree("""
                {"dataActions":[{
                  "bindingId":"b1","event":"lookupVendor","actionCode":"LOOKUP",
                  "responseMapping":{"name":"vendorName"}
                }]}
                """);

        assertThrows(ServiceException.class,
                () -> validator.validate(schema, missingEvent));
        assertThrows(ServiceException.class,
                () -> validator.validate(schema, missingField));
    }

    @Test
    void rejectsMalformedRequestMapping() throws Exception {
        var schema = objectMapper.readTree("""
                {"components":[
                  {"type":"textfield","key":"subject"},
                  {"type":"button","key":"lookup","action":"event","event":"lookupVendor"}
                ]}
                """);
        var invalidPath = objectMapper.readTree("""
                {"dataActions":[{
                  "bindingId":"b1","event":"lookupVendor","actionCode":"LOOKUP",
                  "requestMapping":{"subject":{"path":"submission.subject"}}
                }]}
                """);

        assertThrows(ServiceException.class,
                () -> validator.validate(schema, invalidPath));
    }

    @Test
    void acceptsNullRequestMappingAsEmptyMapping() throws Exception {
        var schema = objectMapper.readTree("""
                {"components":[
                  {"type":"button","key":"lookup","action":"event","event":"lookupVendor"}
                ]}
                """);
        var uiSchema = objectMapper.readTree("""
                {"dataActions":[{
                  "bindingId":"b1","event":"lookupVendor","actionCode":"LOOKUP",
                  "requestMapping":null
                }]}
                """);

        assertDoesNotThrow(() -> validator.validate(schema, uiSchema));
    }

    @Test
    void rejectsRequestMappingToMissingField() throws Exception {
        var schema = objectMapper.readTree("""
                {"components":[
                  {"type":"textfield","key":"subject"},
                  {"type":"button","key":"lookup","action":"event","event":"lookupVendor"}
                ]}
                """);
        var uiSchema = objectMapper.readTree("""
                {"dataActions":[{
                  "bindingId":"b1","event":"lookupVendor","actionCode":"LOOKUP",
                  "requestMapping":{"subject":"submission.missingField"}
                }]}
                """);

        assertThrows(ServiceException.class,
                () -> validator.validate(schema, uiSchema));
    }

    @Test
    void rejectsBlankResponseMappingSourcePath() throws Exception {
        var schema = objectMapper.readTree("""
                {"components":[
                  {"type":"textfield","key":"subject"},
                  {"type":"button","key":"lookup","action":"event","event":"lookupVendor"}
                ]}
                """);
        var uiSchema = objectMapper.readTree("""
                {"dataActions":[{
                  "bindingId":"b1","event":"lookupVendor","actionCode":"LOOKUP",
                  "responseMapping":{"":"subject"}
                }]}
                """);

        assertThrows(ServiceException.class,
                () -> validator.validate(schema, uiSchema));
    }

    @Test
    void rejectsDuplicateResponseMappingTarget() throws Exception {
        var schema = objectMapper.readTree("""
                {"components":[
                  {"type":"textfield","key":"subject"},
                  {"type":"button","key":"lookup","action":"event","event":"lookupVendor"}
                ]}
                """);
        var uiSchema = objectMapper.readTree("""
                {"dataActions":[{
                  "bindingId":"b1","event":"lookupVendor","actionCode":"LOOKUP",
                  "responseMapping":{"vendorId":"subject","vendorName":"subject"}
                }]}
                """);

        assertThrows(ServiceException.class,
                () -> validator.validate(schema, uiSchema));
    }

    @Test
    void rejectsDataActionTargetsWithConflictingPurposes() throws Exception {
        var schema = objectMapper.readTree("""
                {"components":[
                  {"type":"textfield","key":"subject"},
                  {"type":"textfield","key":"status"},
                  {"type":"button","key":"lookup","action":"event","event":"lookupVendor"}
                ]}
                """);
        var responseAndStatus = objectMapper.readTree("""
                {"dataActions":[{
                  "bindingId":"b1","event":"lookupVendor","actionCode":"LOOKUP",
                  "responseMapping":{"vendorName":"subject"},"statusTarget":"subject"
                }]}
                """);
        var statusAndError = objectMapper.readTree("""
                {"dataActions":[{
                  "bindingId":"b1","event":"lookupVendor","actionCode":"LOOKUP",
                  "statusTarget":"status","errorTarget":"status"
                }]}
                """);

        assertThrows(ServiceException.class,
                () -> validator.validate(schema, responseAndStatus));
        assertThrows(ServiceException.class,
                () -> validator.validate(schema, statusAndError));
    }
}

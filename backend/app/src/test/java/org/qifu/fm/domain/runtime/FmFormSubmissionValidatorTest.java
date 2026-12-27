package org.qifu.fm.domain.runtime;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;

import tools.jackson.databind.ObjectMapper;

class FmFormSubmissionValidatorTest {
    private static final String APPLICANT_SCHEMA = """
            {"components":[{"type":"columns","columns":[{"components":[
              {"type":"select","key":"applicantAccount","dataSrc":"values",
               "data":{"values":[{"label":"","value":""}]},"validate":{"required":true}},
              {"type":"select","key":"applicantAssignmentId","dataSrc":"values",
               "data":{"values":[]},"validate":{"required":true}}
            ]}]}]}
            """;

    @Test
    void onlyWaivesEmptyRequiredFieldsForKnownHiddenTextConditions() {
        String schema = """
                {"components":[{"type":"textfield","key":"toggle"},
                  {"type":"number","key":"detail","validate":{"required":true},
                   "conditional":%s}]}
                """;
        for (String condition : List.of(
                "{\"when\":\"toggle\",\"eq\":\"yes\",\"show\":true}",
                "{\"conjunction\":\"all\",\"conditions\":[{\"component\":\"toggle\",\"operator\":\"isEqual\",\"value\":\"yes\"}]}")) {
            String form = schema.formatted(condition);
            assertDoesNotThrow(() -> validator.validate(form, Map.of("toggle", "no")));
            assertThrows(ServiceException.class, () -> validator.validate(form, Map.of("toggle", "yes")));
            assertThrows(ServiceException.class, () -> validator.validate(form, Map.of()));
            assertThrows(ServiceException.class, () -> validator.validate(form, Map.of("toggle", "no", "detail", "bad")));
            assertThrows(ServiceException.class, () -> validator.validate(
                    form.replace("\"conditional\":", "\"validateWhenHidden\":true,\"conditional\":"),
                    Map.of("toggle", "no")));
        }
    }

    @Test
    void dynamicApplicantSelectionsRequireVerifiedIdentity() {
        Map<String, Object> data = Map.of("applicantAccount", "alice", "applicantAssignmentId", "a1");
        assertDoesNotThrow(() -> validator.validate(APPLICANT_SCHEMA, data, "alice", "a1"));
        assertThrows(ServiceException.class, () -> validator.validate(APPLICANT_SCHEMA, data));
        assertThrows(ServiceException.class, () -> validator.validate(APPLICANT_SCHEMA, data, "bob", "a1"));
        assertThrows(ServiceException.class, () -> validator.validate(APPLICANT_SCHEMA, data, "alice", "a2"));
        assertThrows(ServiceException.class, () -> validator.validate(APPLICANT_SCHEMA,
                Map.of("applicantAccount", "alice"), "alice", "a1"));
    }

    @Test
    void editsCannotReplaceTheSavedAssignment() {
        Map<String, Object> saved = Map.of("applicantAccount", "alice", "applicantAssignmentId", "a1");
        assertDoesNotThrow(() -> validator.validateUpdate(APPLICANT_SCHEMA, saved, saved));
        assertThrows(ServiceException.class, () -> validator.validateUpdate(APPLICANT_SCHEMA,
                Map.of("applicantAccount", "alice", "applicantAssignmentId", "a2"), saved));
    }

    @Test
    void applicantSelectionsDoNotRelaxOtherChoices() {
        Map<String, Object> data = Map.of("applicantAccount", "alice", "applicantAssignmentId", "a1");
        String fixed = APPLICANT_SCHEMA.replace("\"values\":[]", "\"values\":[{\"value\":\"a2\"}]");
        assertThrows(ServiceException.class, () -> validator.validate(fixed, data, "alice", "a1"));
        String unrelated = APPLICANT_SCHEMA.replace("applicantAccount", "supplier");
        assertThrows(ServiceException.class, () -> validator.validate(unrelated,
                Map.of("supplier", "alice", "applicantAssignmentId", "a1"), "alice", "a1"));
        String nested = "{\"components\":[{\"type\":\"container\",\"key\":\"other\","
                + APPLICANT_SCHEMA.trim().substring(1) + "]}";
        assertThrows(ServiceException.class, () -> validator.validate(nested, Map.of("other", data), "alice", "a1"));
    }

    private static final String SCHEMA = """
            {"components":[
              {"type":"textfield","key":"subject","label":"主旨",
               "validate":{"required":true,"minLength":3,"maxLength":20}},
              {"type":"number","key":"amount","label":"金額",
               "validate":{"required":true,"min":1,"max":10000}},
              {"type":"email","key":"email","label":"Email"},
              {"type":"datagrid","key":"items","label":"明細",
               "validate":{"required":true},"components":[
                {"type":"textfield","key":"name","label":"品名",
                 "validate":{"required":true}}
              ]}
            ]}
            """;

    private final FmFormSubmissionValidator validator =
            new FmFormSubmissionValidator(new ObjectMapper());

    @Test
    void rejectsSubmittedDocumentNumberEvenWhenPublishedSchemaDeclaresIt() {
        String schema = """
                {"components":[{"type":"textfield","key":"documentNumber",
                  "input":true,"persistent":false},
                  {"type":"textfield","key":"subject"}]}
                """;
        assertDoesNotThrow(() -> validator.validate(schema, Map.of("subject", "request")));
        assertThrows(ServiceException.class, () -> validator.validate(schema,
                Map.of("subject", "request", "documentNumber", "FAKE-001")));
    }

    @Test
    void rejectsSubmittedDocumentNumberInsideNestedScope() {
        String schema = """
                {"components":[{"type":"container","key":"details","components":[
                  {"type":"textfield","key":"documentNumber","input":true,
                   "persistent":false}]}]}
                """;
        assertThrows(ServiceException.class, () -> validator.validate(schema,
                Map.of("details", Map.of("documentNumber", "FAKE-001"))));
    }

    @Test
    void enforcesPublishedLegacyAcceptanceDateRule() {
        String schema = """
                {"components":[
                  {"type":"textfield","key":"deliveryDate","validate":{
                    "custom":"valid = !input || !data.acceptanceDate || input <= data.acceptanceDate ? true : \\"到貨日期不得晚於驗收日期\\";"}},
                  {"type":"textfield","key":"acceptanceDate"}
                ]}
                """;
        assertDoesNotThrow(() -> validator.validate(schema, Map.of(
                "deliveryDate", "2026-10-01", "acceptanceDate", "2026-10-02")));
        assertThrows(ServiceException.class, () -> validator.validate(schema, Map.of(
                "deliveryDate", "2026-10-03", "acceptanceDate", "2026-10-02")));
    }

    @Test
    void rejectsUnknownPublishedCustomRule() {
        String schema = """
                {"components":[{"type":"textfield","key":"name",
                  "validate":{"custom":"valid = true;"}}]}
                """;
        assertThrows(ServiceException.class,
                () -> validator.validate(schema, Map.of("name", "example")));
    }

    @Test
    void acceptsValidSubmission() {
        Map<String, Object> data = Map.of(
                "subject", "CNC 刀具", "amount", 2500,
                "email", "buyer@example.com",
                "items", List.of(Map.of("name", "鎗刀")));

        assertDoesNotThrow(() -> validator.validate(SCHEMA, data));
    }

    @Test
    void rejectsMultipleAttachmentsInSingleFileField() {
        String schema = """
                {"components":[{"type":"file","key":"receipt","multiple":false}]}
                """;
        assertDoesNotThrow(() -> validator.validate(
                schema, Map.of("receipt", List.of("attachment-1"))));
        assertThrows(ServiceException.class, () -> validator.validate(
                schema, Map.of("receipt", List.of("attachment-1", "attachment-2"))));
    }

    @Test
    void rejectsMissingRequiredField() {
        Map<String, Object> data = Map.of(
                "amount", 2500, "items", List.of(Map.of("name", "鎗刀")));

        assertThrows(ServiceException.class, () -> validator.validate(SCHEMA, data));
    }

    @Test
    void rejectsWrongTypeAndOutOfRangeNumber() {
        Map<String, Object> wrongType = Map.of(
                "subject", "CNC", "amount", "2500",
                "items", List.of(Map.of("name", "鎗刀")));
        Map<String, Object> outOfRange = Map.of(
                "subject", "CNC", "amount", 10001,
                "items", List.of(Map.of("name", "鎗刀")));

        assertThrows(ServiceException.class, () -> validator.validate(SCHEMA, wrongType));
        assertThrows(ServiceException.class, () -> validator.validate(SCHEMA, outOfRange));
    }

    @Test
    void validatesNestedGridRowsAndEmail() {
        Map<String, Object> data = Map.of(
                "subject", "CNC", "amount", 2500, "email", "invalid",
                "items", List.of(Map.of("quantity", 1)));

        assertThrows(ServiceException.class, () -> validator.validate(SCHEMA, data));
    }

    @Test
    void rejectsNonObjectGridRowsAndWrongGridContainerType() {
        Map<String, Object> scalarRow = Map.of(
                "subject", "CNC", "amount", 2500,
                "items", List.of("not-an-object"));
        Map<String, Object> wrongGridType = Map.of(
                "subject", "CNC", "amount", 2500,
                "items", "not-an-array");

        assertThrows(ServiceException.class, () -> validator.validate(SCHEMA, scalarRow));
        assertThrows(ServiceException.class, () -> validator.validate(SCHEMA, wrongGridType));
    }

    @Test
    void rejectsNonObjectContainerValue() {
        String schema = """
                {"components":[
                  {"type":"container","key":"requester","label":"申請人",
                   "components":[{"type":"textfield","key":"account"}]}
                ]}
                """;

        assertThrows(ServiceException.class, () -> validator.validate(
                schema, Map.of("requester", "not-an-object")));
    }

    @Test
    void rejectsInvalidPublishedSchema() {
        assertThrows(ServiceException.class, () -> validator.validate("{}", Map.of()));
        assertThrows(ServiceException.class, () -> validator.validate("not-json", Map.of()));
    }

    @Test
    void rejectsUndeclaredFields() {
        Map<String, Object> data = Map.of(
                "subject", "CNC", "amount", 2500,
                "items", List.of(Map.of("name", "鎗刀", "unitCost", 500)),
                "approvalOverride", true);

        assertThrows(ServiceException.class, () -> validator.validate(SCHEMA, data));
    }

    @Test
    void validatesNativeDateInputAsText() {
        String schema = """
                {"components":[
                  {"type":"input","inputType":"date","key":"requestDate",
                   "label":"申請日期","validate":{"required":true}}
                ]}
                """;

        assertDoesNotThrow(() -> validator.validate(
                schema, Map.of("requestDate", "2026-08-13")));
        assertThrows(ServiceException.class, () -> validator.validate(
                schema, Map.of("requestDate", 20260813)));
    }

    @Test
    void ignoresBlankFormIoValidationLimits() {
        String schema = """
                {"components":[
                  {"type":"textfield","key":"nameZh","label":"中文姓名",
                   "validate":{"required":true,"minLength":"","maxLength":""}},
                  {"type":"number","key":"quantity","label":"印製數量",
                   "validate":{"required":true,"min":"","max":""}}
                ]}
                """;

        assertDoesNotThrow(() -> validator.validate(
                schema, Map.of("nameZh", "王小明", "quantity", 100)));
    }

    @Test
    void reportsMalformedValidationLimitsAsSchemaErrors() {
        String schema = """
                {"components":[
                  {"type":"textfield","key":"subject","label":"主旨",
                   "validate":{"maxLength":"not-a-number"}}
                ]}
                """;

        assertThrows(ServiceException.class, () -> validator.validate(
                schema, Map.of("subject", "名片申請")));
    }

    @Test
    void rejectsValuesOutsideFixedChoicesButLeavesDynamicSelectToItsSource() {
        String schema = """
                {"components":[
                  {"type":"select","key":"category","dataSrc":"values",
                   "data":{"values":[{"label":"設備","value":"EQUIPMENT"}]}},
                  {"type":"radio","key":"decision","values":[
                    {"label":"同意","value":"YES"}]},
                  {"type":"selectboxes","key":"tags","values":[
                    {"label":"急件","value":"URGENT"}]},
                  {"type":"select","key":"vendor","dataSrc":"url",
                   "data":{"url":"https://example.invalid/vendors"}}
                ]}
                """;
        assertDoesNotThrow(() -> validator.validate(schema, Map.of(
                "category", "EQUIPMENT", "decision", "YES",
                "tags", Map.of("URGENT", true), "vendor", "VENDOR-42")));
        assertThrows(ServiceException.class, () -> validator.validate(schema,
                Map.of("category", "UNKNOWN")));
        assertThrows(ServiceException.class, () -> validator.validate(schema,
                Map.of("decision", "NO")));
        assertThrows(ServiceException.class, () -> validator.validate(schema,
                Map.of("tags", Map.of("UNLISTED", true))));
    }

    @Test
    void checksEveryValueOfMultipleFixedSelect() {
        String schema = """
                {"components":[{"type":"select","key":"regions","multiple":true,
                  "dataSrc":"values","data":{"values":[
                    {"label":"北部","value":"NORTH"},
                    {"label":"南部","value":"SOUTH"}]}}]}
                """;
        assertDoesNotThrow(() -> validator.validate(schema,
                Map.of("regions", List.of("NORTH", "SOUTH"))));
        assertThrows(ServiceException.class, () -> validator.validate(schema,
                Map.of("regions", List.of("NORTH", "UNKNOWN"))));
    }

    @Test
    void acceptsFormioNormalizedNumericAndBooleanFixedChoices() {
        String schema = """
                {"components":[
                  {"type":"select","key":"amount","dataSrc":"values",
                   "data":{"values":[{"label":"一百","value":"100"}]}},
                  {"type":"radio","key":"confirmed","values":[
                    {"label":"是","value":"true"}]}
                ]}
                """;
        assertDoesNotThrow(() -> validator.validate(schema,
                Map.of("amount", 100, "confirmed", true)));
    }
}

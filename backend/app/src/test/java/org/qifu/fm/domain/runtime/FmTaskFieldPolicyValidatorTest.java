package org.qifu.fm.domain.runtime;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;

import tools.jackson.databind.ObjectMapper;

class FmTaskFieldPolicyValidatorTest {

    private final FmTaskFieldPolicyValidator validator =
            new FmTaskFieldPolicyValidator(new ObjectMapper());

    @Test
    void salaryUpdatesRespectManagerAndHrPolicies() {
        String manager = """
                {"default":"READ","fields":{"salary":"HIDDEN","note":"EDIT","paySlip":"NONE"}}
                """;
        String hr = """
                {"default":"READ","fields":{"salary":"EDIT","paySlip":"READ"}}
                """;
        var saved = Map.<String, Object>of("salary", 53000, "paySlip", List.of("QA"), "note", "A");
        var changed = new java.util.HashMap<>(saved);
        changed.put("salary", 54000);
        assertThrows(ServiceException.class, () -> validator.validateChanges(manager, saved, changed));
        assertDoesNotThrow(() -> validator.validateChanges(hr, saved, changed));
        changed.put("salary", 53000);
        changed.put("note", "B");
        assertDoesNotThrow(() -> validator.validateChanges(manager, saved, changed));
        changed.remove("paySlip");
        assertThrows(ServiceException.class, () -> validator.validateChanges(manager, saved, changed));
    }

    @Test
    void editableGridCannotReplaceReadOnlyProof() {
        String policy = """
                {"default":"EDIT","fields":{"items[].proof":"READ"}}
                """;
        var saved = Map.<String, Object>of("items", List.of(Map.of("proof", List.of("A"))));
        assertThrows(ServiceException.class, () -> validator.validateChanges(policy, saved,
                Map.of("items", List.of(Map.of("proof", List.of("B"))))));
        assertDoesNotThrow(() -> validator.validateChanges(policy, saved,
                Map.of("items", List.of(Map.of("proof", List.of("A"), "note", "changed")))));
    }

    @Test
    void allowsOnlyEditFieldsToChange() {
        String policy = "{\"default\":\"READ\",\"fields\":{\"comment\":\"EDIT\"}}";
        assertDoesNotThrow(() -> validator.validateChanges(
                policy,
                Map.of("amount", 100, "comment", "old"),
                Map.of("amount", 100, "comment", "new")));
        assertThrows(ServiceException.class, () -> validator.validateChanges(
                policy,
                Map.of("amount", 100, "comment", "old"),
                Map.of("amount", 200, "comment", "new")));
    }

    @Test
    void readOnlyGroovyTotalAcceptsEquivalentJsonNumbersOnly() {
        String policy = "{\"default\":\"READ\",\"fields\":{\"amount\":\"EDIT\"}}";
        Map<String, Object> stored = Map.of("amount", 50.0, "total", 1E+2);
        assertDoesNotThrow(() -> validator.validateChanges(policy, stored, Map.of("amount", 25, "total", 100)));
        for (Object changed : List.of("100", 101, new java.math.BigDecimal("100.000000000000001"))) {
            assertThrows(ServiceException.class, () -> validator.validateChanges(
                    policy, stored, Map.of("amount", 25, "total", changed)));
        }
    }

    @Test
    void rejectsInvalidPolicy() {
        assertThrows(ServiceException.class,
                () -> validator.validateConfiguration(
                        "{\"default\":\"ADMIN\",\"fields\":{}}"));
    }

    @Test
    void comparesFormioFileObjectsByAttachmentId() {
        String policy = "{\"default\":\"READ\",\"fields\":{}}";
        String attachmentId = "53d6f9bf-f3b4-446a-9d4d-d088d818b87a";
        assertDoesNotThrow(() -> validator.validateChanges(
                policy,
                Map.of("attachments", List.of(attachmentId)),
                Map.of("attachments", List.of(Map.of(
                        "name", "hata.png",
                        "url", "#flowmint-attachment-" + attachmentId,
                        "size", 217760)))));
        assertThrows(ServiceException.class, () -> validator.validateChanges(
                policy,
                Map.of("attachments", List.of(attachmentId)),
                Map.of("attachments", List.of(Map.of(
                        "attachmentId", "different-attachment")))));
    }

    @Test
    void allowsOnlyConfiguredDataGridChildFieldToChange() {
        String policy = "{\"default\":\"READ\",\"fields\":{"
                + "\"acceptanceItems[].assetTag\":\"EDIT\"}}";
        Map<String, Object> current = Map.of("acceptanceItems", List.of(Map.of(
                "orderLineNo", 1,
                "acceptedQuantity", 2,
                "assetTag", "")));
        Map<String, Object> tagChanged = Map.of("acceptanceItems", List.of(Map.of(
                "orderLineNo", 1,
                "acceptedQuantity", 2,
                "assetTag", "A-001")));
        Map<String, Object> quantityChanged = Map.of("acceptanceItems", List.of(Map.of(
                "orderLineNo", 1,
                "acceptedQuantity", 99,
                "assetTag", "A-001")));

        assertDoesNotThrow(() -> validator.validateChanges(policy, current, tagChanged));
        assertThrows(ServiceException.class,
                () -> validator.validateChanges(policy, current, quantityChanged));
    }
}

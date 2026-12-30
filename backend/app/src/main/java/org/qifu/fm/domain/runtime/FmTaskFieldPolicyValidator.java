package org.qifu.fm.domain.runtime;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.qifu.base.exception.ServiceException;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class FmTaskFieldPolicyValidator {

    private static final Set<String> POLICIES = Set.of("HIDDEN", "READ", "EDIT", "NONE");

    private final ObjectMapper objectMapper;

    public FmTaskFieldPolicyValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void validateConfiguration(String fieldPolicy) throws ServiceException {
        parsePolicy(fieldPolicy);
    }

    public void validateChanges(
            String fieldPolicy,
            Map<String, Object> currentData,
            Map<String, Object> submittedData) throws ServiceException {
        JsonNode policy = parsePolicy(fieldPolicy);
        String defaultPolicy = normalized(policy.path("default").asString("READ"));
        JsonNode fields = policy.path("fields");
        Set<String> keys = new HashSet<>(currentData.keySet());
        keys.addAll(submittedData.keySet());
        for (String key : keys) {
            String access = normalized(fields.path(key).asString(defaultPolicy));
            if (equivalent(currentData.get(key), submittedData.get(key))) {
                continue;
            }
            if ("EDIT".equals(access)) {
                validateRestrictedChildren(key, currentData.get(key), submittedData.get(key), fields);
                continue;
            }
            if (validateNestedGridChanges(
                    key, currentData.get(key), submittedData.get(key), fields)) {
                continue;
            }
            throw new ServiceException("欄位「" + key + "」不允許在目前關卡修改");
        }
    }

    private void validateRestrictedChildren(String key, Object current, Object submitted, JsonNode fields) {
        String prefix = key + "[].";
        for (var field : fields.properties()) {
            if (!field.getKey().startsWith(prefix) || "EDIT".equals(normalized(field.getValue().asString()))) {
                continue;
            }
            String child = field.getKey().substring(prefix.length());
            List<?> before = current instanceof List<?> rows ? rows : List.of();
            List<?> after = submitted instanceof List<?> rows ? rows : List.of();
            for (int i = 0; i < Math.max(before.size(), after.size()); i++) {
                Object oldValue = i < before.size() && before.get(i) instanceof Map<?, ?> row ? row.get(child) : null;
                Object newValue = i < after.size() && after.get(i) instanceof Map<?, ?> row ? row.get(child) : null;
                if (!equivalent(oldValue, newValue)) {
                    throw new ServiceException("欄位「" + field.getKey() + "」不允許在目前關卡修改");
                }
            }
        }
    }

    private boolean validateNestedGridChanges(
            String key, Object currentValue, Object submittedValue, JsonNode fields)
            throws ServiceException {
        String prefix = key + "[].";
        Map<String, String> nestedPolicies = new java.util.LinkedHashMap<>();
        fields.properties().forEach(entry -> {
            if (entry.getKey().startsWith(prefix) && entry.getValue().isString()) {
                nestedPolicies.put(
                        entry.getKey().substring(prefix.length()),
                        normalized(entry.getValue().asString()));
            }
        });
        if (nestedPolicies.isEmpty()
                || !(currentValue instanceof List<?> currentRows)
                || !(submittedValue instanceof List<?> submittedRows)
                || currentRows.size() != submittedRows.size()) {
            return false;
        }
        for (int index = 0; index < currentRows.size(); index++) {
            if (!(currentRows.get(index) instanceof Map<?, ?> currentRow)
                    || !(submittedRows.get(index) instanceof Map<?, ?> submittedRow)) {
                return false;
            }
            Set<Object> rowKeys = new HashSet<>(currentRow.keySet());
            rowKeys.addAll(submittedRow.keySet());
            for (Object rowKeyValue : rowKeys) {
                String rowKey = String.valueOf(rowKeyValue);
                if (equivalent(currentRow.get(rowKeyValue), submittedRow.get(rowKeyValue))) {
                    continue;
                }
                if (!"EDIT".equals(nestedPolicies.get(rowKey))) {
                    throw new ServiceException("欄位「" + key + "[" + index + "]."
                            + rowKey + "」不允許在目前關卡修改");
                }
            }
        }
        return true;
    }

    private boolean equivalent(Object currentValue, Object submittedValue) {
        if (java.util.Objects.deepEquals(currentValue, submittedValue)) {
            return true;
        }
        // Groovy may store 1E+2 while the browser submits the same JSON number as 100.
        if (currentValue instanceof Number current && submittedValue instanceof Number submitted) {
            try {
                return new java.math.BigDecimal(current.toString())
                        .compareTo(new java.math.BigDecimal(submitted.toString())) == 0;
            } catch (NumberFormatException invalidNumber) {
                return false;
            }
        }
        List<String> currentAttachments = attachmentIds(currentValue);
        List<String> submittedAttachments = attachmentIds(submittedValue);
        return currentAttachments != null
                && submittedAttachments != null
                && currentAttachments.equals(submittedAttachments);
    }

    private List<String> attachmentIds(Object value) {
        if (!(value instanceof List<?> values)) {
            return null;
        }
        List<String> ids = new ArrayList<>();
        for (Object item : values) {
            if (item instanceof String id) {
                ids.add(id);
                continue;
            }
            if (!(item instanceof Map<?, ?> file)) {
                return null;
            }
            Object attachmentId = file.get("attachmentId");
            if (attachmentId instanceof String id && !id.isBlank()) {
                ids.add(id);
                continue;
            }
            Object url = file.get("url");
            String prefix = "#flowmint-attachment-";
            if (url instanceof String text && text.startsWith(prefix)
                    && text.length() > prefix.length()) {
                ids.add(text.substring(prefix.length()));
                continue;
            }
            return null;
        }
        return ids;
    }

    public JsonNode parsePolicy(String fieldPolicy) throws ServiceException {
        try {
            JsonNode policy = objectMapper.readTree(fieldPolicy);
            if (!policy.isObject() || !policy.path("fields").isObject()) {
                throw new ServiceException("待辦欄位權限設定格式錯誤");
            }
            JsonNode startForm = policy.path("startForm");
            if (!startForm.isMissingNode() && !startForm.isBoolean()) {
                throw new ServiceException("起單用表單設定須為布林值");
            }
            String defaultPolicy = normalized(policy.path("default").asString("READ"));
            if (!POLICIES.contains(defaultPolicy)) {
                throw new ServiceException("待辦欄位預設權限不正確");
            }
            var fields = policy.path("fields").properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (field.getKey().isBlank() || !field.getValue().isString()
                        || !POLICIES.contains(normalized(field.getValue().asString()))) {
                    throw new ServiceException("待辦欄位權限設定不正確：" + field.getKey());
                }
            }
            return policy;
        } catch (ServiceException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ServiceException("待辦欄位權限設定格式錯誤");
        }
    }

    private String normalized(String value) {
        return value == null ? "" : value.trim().toUpperCase(java.util.Locale.ROOT);
    }
}

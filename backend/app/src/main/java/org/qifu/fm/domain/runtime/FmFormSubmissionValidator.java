package org.qifu.fm.domain.runtime;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import org.apache.commons.lang3.StringUtils;
import org.qifu.base.exception.ServiceException;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class FmFormSubmissionValidator {

    // Compatibility for the one published legacy Form.io custom rule.
    private static final String LEGACY_DELIVERY_DATE_RULE =
            "valid = !input || !data.acceptanceDate || input <= data.acceptanceDate ? true : \"到貨日期不得晚於驗收日期\";";

    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    private final ObjectMapper objectMapper;

    public FmFormSubmissionValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void validate(String schemaContent, Map<String, Object> formData)
            throws ServiceException {
        validate(schemaContent, formData, null, null);
    }

    // On edits, only the identity already verified at submission is trusted.
    public void validateUpdate(String schemaContent, Map<String, Object> formData,
            Map<String, Object> saved) throws ServiceException {
        validate(schemaContent, formData,
                saved.get(FmSystemFormFields.APPLICANT_ACCOUNT) instanceof String account ? account : null,
                saved.get(FmSystemFormFields.APPLICANT_ASSIGNMENT_ID) instanceof String id ? id : null);
    }

    public void validate(String schemaContent, Map<String, Object> formData,
            String verifiedAccount, String verifiedAssignmentId) throws ServiceException {
        if (StringUtils.isBlank(schemaContent) || formData == null) {
            throw new ServiceException("表單 Schema 或送出資料不可為空");
        }
        JsonNode schema = parse(schemaContent);
        JsonNode components = schema.path("components");
        if (!schema.isObject() || !components.isArray()) {
            throw new ServiceException("已發布表單的 Form.io Schema 格式錯誤");
        }
        List<String> errors = new ArrayList<>();
        validateScope(components, formData, "", errors,
                new Applicant(verifiedAccount, verifiedAssignmentId));
        if (!errors.isEmpty()) {
            throw new ServiceException("表單資料驗證失敗：" + String.join("；", errors));
        }
    }

    private JsonNode parse(String schemaContent) throws ServiceException {
        try {
            return objectMapper.readTree(schemaContent);
        } catch (RuntimeException exception) {
            throw new ServiceException("已發布表單的 Form.io Schema 無法解析");
        }
    }

    private void validateComponents(JsonNode components, Map<String, Object> data,
            String parentPath, List<String> errors, Applicant applicant) {
        for (JsonNode component : components) {
            validateComponent(component, data, parentPath, errors, applicant);
        }
    }

    private void validateScope(JsonNode components, Map<String, Object> data,
            String parentPath, List<String> errors, Applicant applicant) {
        Set<String> declaredKeys = new java.util.HashSet<>();
        collectScopeKeys(components, declaredKeys);
        for (String key : data.keySet()) {
            if (FmSystemFormFields.DOCUMENT_NUMBER.equals(key)) {
                errors.add("documentNumber is a display-only system field");
            } else if (!declaredKeys.contains(key)) {
                String path = StringUtils.isBlank(parentPath) ? key : parentPath + "." + key;
                errors.add(path + " 不是 Schema 宣告的欄位");
            }
        }
        validateComponents(components, data, parentPath, errors, applicant);
    }

    private void collectScopeKeys(JsonNode components, Set<String> keys) {
        for (JsonNode component : components) {
            String key = component.path("key").asString("");
            String type = component.path("type").asString("");
            if (StringUtils.isNotBlank(key) && !isLayout(type)) {
                keys.add(key);
            }
            if (!"container".equals(type)
                    && !"datagrid".equals(type)
                    && !"editgrid".equals(type)) {
                collectScopeKeys(component.path("components"), keys);
                for (JsonNode column : component.path("columns")) {
                    collectScopeKeys(column.path("components"), keys);
                }
                for (JsonNode row : component.path("rows")) {
                    for (JsonNode cell : row) {
                        collectScopeKeys(cell.path("components"), keys);
                    }
                }
            }
        }
    }

    private void validateComponent(JsonNode component, Map<String, Object> data,
            String parentPath, List<String> errors, Applicant applicant) {
        String key = component.path("key").asString("");
        String type = component.path("type").asString("");
        Object value = StringUtils.isBlank(key) ? null : data.get(key);
        String path = StringUtils.isBlank(parentPath) ? key : parentPath + "." + key;

        validateLegacyCustomRule(component, data, value, path, errors);

        if (!isLayout(type) && component.path("input").asBoolean(true)) {
            validateValue(component, value, path, errors, applicant, data);
        }
        if ("container".equals(type)) {
            if (!isEmpty(value) && !(value instanceof Map<?, ?>)) {
                errors.add(label(component, path) + " 必須為物件");
                return;
            }
            if (value instanceof Map<?, ?> nested) {
                validateScope(component.path("components"), stringMap(nested), path, errors, null);
            }
            return;
        }
        if ("datagrid".equals(type) || "editgrid".equals(type)) {
            if (!isEmpty(value) && !(value instanceof Collection<?>)) {
                errors.add(label(component, path) + " 必須為陣列");
                return;
            }
            if (!(value instanceof Collection<?> rows)) {
                return;
            }
            int index = 0;
            for (Object row : rows) {
                if (row instanceof Map<?, ?> nested) {
                    validateScope(component.path("components"), stringMap(nested),
                            path + "[" + index + "]", errors, null);
                } else {
                    errors.add(path + "[" + index + "] 必須為物件");
                }
                index++;
            }
            return;
        }
        validateNestedLayout(component, data, parentPath, errors, applicant);
    }

    private void validateLegacyCustomRule(JsonNode component, Map<String, Object> data,
            Object value, String path, List<String> errors) {
        JsonNode rules = component.path("validate");
        JsonNode custom = rules.path("custom");
        JsonNode json = rules.path("json");
        if (configured(json)) {
            errors.add(path + " 使用後端不支援的自訂驗證規則");
        }
        if (!configured(custom)) return;
        if (!"deliveryDate".equals(component.path("key").asString())
                || !LEGACY_DELIVERY_DATE_RULE.equals(custom.asString())) {
            errors.add(path + " 使用後端不支援的自訂驗證規則");
            return;
        }
        Object acceptanceDate = data.get("acceptanceDate");
        if (isEmpty(value) || isEmpty(acceptanceDate)) return;
        try {
            if (LocalDate.parse(String.valueOf(value))
                    .isAfter(LocalDate.parse(String.valueOf(acceptanceDate)))) {
                errors.add("到貨日期不得晚於驗收日期");
            }
        } catch (DateTimeParseException exception) {
            errors.add(path + " 或驗收日期格式錯誤");
        }
    }

    private boolean configured(JsonNode rule) {
        return !rule.isMissingNode() && !rule.isNull()
                && !(rule.isString() && StringUtils.isBlank(rule.asString()))
                && !((rule.isArray() || rule.isObject()) && rule.isEmpty());
    }

    private void validateNestedLayout(JsonNode component, Map<String, Object> data,
            String parentPath, List<String> errors, Applicant applicant) {
        validateComponents(component.path("components"), data, parentPath, errors, applicant);
        for (JsonNode column : component.path("columns")) {
            validateComponents(column.path("components"), data, parentPath, errors, applicant);
        }
        for (JsonNode row : component.path("rows")) {
            for (JsonNode cell : row) {
                validateComponents(cell.path("components"), data, parentPath, errors, applicant);
            }
        }
    }

    // Unknown or missing drivers must not silently remove a required constraint.
    private boolean hiddenByTextCondition(JsonNode component, Map<String, Object> data) {
        JsonNode conditional = component.path("conditional");
        if (component.path("validateWhenHidden").asBoolean(false)
                || configured(component.path("customConditional")) || configured(conditional.path("json"))) {
            return false;
        }
        String driver = conditional.path("when").asString("");
        JsonNode expected = conditional.path("eq");
        JsonNode conditions = conditional.path("conditions");
        if (conditions.isArray() && !conditions.isEmpty()) {
            if (!driver.isBlank() || conditions.size() != 1
                    || !"isEqual".equals(conditions.get(0).path("operator").asString(""))) {
                return false;
            }
            driver = conditions.get(0).path("component").asString("");
            expected = conditions.get(0).path("value");
        }
        String show = conditional.path("show").asString("true");
        if (driver.isBlank() || !expected.isString() || !(data.get(driver) instanceof String actual)
                || !("true".equals(show) || "false".equals(show))) {
            return false;
        }
        return actual.equals(expected.asString()) != Boolean.parseBoolean(show);
    }

    private void validateValue(JsonNode component, Object value, String path,
            List<String> errors, Applicant applicant, Map<String, Object> data) {
        JsonNode rules = component.path("validate");
        if (rules.path("required").asBoolean(false) && isEmpty(value)
                && !hiddenByTextCondition(component, data)) {
            errors.add(label(component, path) + " 為必填");
            return;
        }
        if (isEmpty(value)) {
            return;
        }
        if ("file".equals(component.path("type").asString())
                && !component.path("multiple").asBoolean(false)) {
            if (value instanceof Collection<?> files) {
                if (files.size() > 1) {
                    errors.add(label(component, path) + " 最多只能有 1 個附件");
                } else if (!files.isEmpty() && !(files.iterator().next() instanceof String)) {
                    errors.add(label(component, path) + " 附件 ID 必須為文字");
                }
            } else if (!(value instanceof String)) {
                errors.add(label(component, path) + " 附件 ID 必須為文字");
            }
            return;
        }
        if ("selectboxes".equals(component.path("type").asString())
                && hasFixedChoices(component)) {
            validateSelectBoxes(component, value, path, errors);
            return;
        }
        if (component.path("multiple").asBoolean(false)) {
            if (!(value instanceof Collection<?> values)) {
                errors.add(label(component, path) + " 必須為陣列");
                return;
            }
            for (Object item : values) {
                validateScalar(component, rules, item, path, errors, null);
            }
            return;
        }
        validateScalar(component, rules, value, path, errors, applicant);
    }

    private void validateScalar(JsonNode component, JsonNode rules, Object value,
            String path, List<String> errors, Applicant applicant) {
        String type = component.path("type").asString("");
        String name = label(component, path);
        if (("number".equals(type) || "currency".equals(type)) && !(value instanceof Number)) {
            errors.add(name + " 必須為數值");
            return;
        }
        if ("checkbox".equals(type) && !(value instanceof Boolean)) {
            errors.add(name + " 必須為布林值");
            return;
        }
        if (isTextType(type) && !(value instanceof String)) {
            errors.add(name + " 必須為文字");
            return;
        }
        if (("select".equals(type) || "radio".equals(type))
                && hasFixedChoices(component) && !matchesFixedChoice(component, value)
                && !matchesApplicantChoice(component, value, applicant)) {
            errors.add(name + " 不是允許的選項");
            return;
        }
        if (value instanceof Number number) {
            validateNumber(rules, number, name, errors);
        }
        if (value instanceof String text) {
            validateText(component, rules, text, name, errors);
        }
    }

    private record Applicant(String account, String assignmentId) {}

    private boolean matchesApplicantChoice(JsonNode component, Object value, Applicant applicant) {
        if (applicant == null || !"select".equals(component.path("type").asString())
                || !(value instanceof String text) || StringUtils.isBlank(text)) {
            return false;
        }
        // Form.io persists an empty option before Data Actions populate these two selects.
        JsonNode choices = fixedChoices(component);
        if (!choices.isArray() || choices.size() > 1) {
            return false;
        }
        if (choices.size() == 1 && !"".equals(choices.get(0).path("value").asString(null))) {
            return false;
        }
        return switch (component.path("key").asString("")) {
            case FmSystemFormFields.APPLICANT_ACCOUNT -> text.equals(applicant.account());
            case FmSystemFormFields.APPLICANT_ASSIGNMENT_ID -> text.equals(applicant.assignmentId());
            default -> false;
        };
    }

    private boolean hasFixedChoices(JsonNode component) {
        String type = component.path("type").asString("");
        String dataSrc = component.path("dataSrc").asString("values");
        return Set.of("select", "radio", "selectboxes").contains(type)
                && "values".equals(dataSrc);
    }

    private JsonNode fixedChoices(JsonNode component) {
        return "select".equals(component.path("type").asString())
                ? component.path("data").path("values") : component.path("values");
    }

    private boolean matchesFixedChoice(JsonNode component, Object value) {
        JsonNode choices = fixedChoices(component);
        if (!choices.isArray()) {
            return false;
        }
        JsonNode submitted = objectMapper.valueToTree(value);
        String dataType = component.path("dataType").asString("auto");
        for (JsonNode option : choices) {
            JsonNode choice = option.path("value");
            if (choice.equals(submitted)) {
                return true;
            }
            if (choice.isString() && value instanceof Number number
                    && Set.of("auto", "number").contains(dataType)) {
                try {
                    if (new BigDecimal(choice.asString())
                            .compareTo(new BigDecimal(number.toString())) == 0) {
                        return true;
                    }
                } catch (NumberFormatException ignored) {
                    // A text option cannot match a numeric submission.
                }
            }
            if (choice.isString() && value instanceof Boolean booleanValue
                    && Set.of("auto", "boolean").contains(dataType)
                    && Boolean.toString(booleanValue).equals(choice.asString())) {
                return true;
            }
        }
        return false;
    }

    private void validateSelectBoxes(JsonNode component, Object value,
            String path, List<String> errors) {
        String name = label(component, path);
        if (!(value instanceof Map<?, ?> selected)) {
            errors.add(name + " 必須為選項物件");
            return;
        }
        JsonNode choices = fixedChoices(component);
        Set<String> allowed = new java.util.HashSet<>();
        if (choices.isArray()) {
            for (JsonNode option : choices) {
                allowed.add(option.path("value").asString());
            }
        }
        for (Map.Entry<?, ?> entry : selected.entrySet()) {
            if (!(entry.getKey() instanceof String key) || !allowed.contains(key)
                    || !(entry.getValue() instanceof Boolean)) {
                errors.add(name + " 包含不允許的選項");
                return;
            }
        }
    }

    private void validateNumber(JsonNode rules, Number value, String name,
            List<String> errors) {
        BigDecimal number = new BigDecimal(value.toString());
        BigDecimal min = decimalConstraint(rules.path("min"), name, "min", errors);
        BigDecimal max = decimalConstraint(rules.path("max"), name, "max", errors);
        if (min != null && number.compareTo(min) < 0) {
            errors.add(name + " 不可小於 " + min.toPlainString());
        }
        if (max != null && number.compareTo(max) > 0) {
            errors.add(name + " 不可大於 " + max.toPlainString());
        }
    }

    private void validateText(JsonNode component, JsonNode rules, String value,
            String name, List<String> errors) {
        Integer minLength = integerConstraint(
                rules.path("minLength"), name, "minLength", errors);
        Integer maxLength = integerConstraint(
                rules.path("maxLength"), name, "maxLength", errors);
        if (minLength != null && value.length() < minLength) {
            errors.add(name + " 長度不可少於 " + minLength);
        }
        if (maxLength != null && value.length() > maxLength) {
            errors.add(name + " 長度不可超過 " + maxLength);
        }
        String pattern = rules.path("pattern").asString("");
        if (StringUtils.isNotBlank(pattern)) {
            try {
                if (!Pattern.compile(pattern).matcher(value).matches()) {
                    errors.add(name + " 格式不符");
                }
            } catch (PatternSyntaxException exception) {
                errors.add(name + " 的 Schema pattern 無效");
            }
        }
        if ("email".equals(component.path("type").asString())
                && !EMAIL_PATTERN.matcher(value).matches()) {
            errors.add(name + " 不是有效的 Email");
        }
    }

    private Integer integerConstraint(JsonNode node, String name, String rule,
            List<String> errors) {
        String value = node.asString("");
        if (StringUtils.isBlank(value)) {
            return null;
        }
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException exception) {
            errors.add(name + " 的 Schema " + rule + " 必須為整數");
            return null;
        }
    }

    private BigDecimal decimalConstraint(JsonNode node, String name, String rule,
            List<String> errors) {
        String value = node.asString("");
        if (StringUtils.isBlank(value)) {
            return null;
        }
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException exception) {
            errors.add(name + " 的 Schema " + rule + " 必須為數值");
            return null;
        }
    }

    private boolean isLayout(String type) {
        return List.of("columns", "fieldset", "panel", "table", "tabs", "well")
                .contains(type);
    }

    private boolean isTextType(String type) {
        return List.of("day", "datetime", "email", "input", "password", "phoneNumber",
                "textfield", "textarea", "time", "url").contains(type);
    }

    private boolean isEmpty(Object value) {
        return value == null
                || value instanceof String text && StringUtils.isBlank(text)
                || value instanceof Collection<?> collection && collection.isEmpty();
    }

    private String label(JsonNode component, String path) {
        return component.path("label").asString(StringUtils.defaultIfBlank(path, "未命名欄位"));
    }

    private Map<String, Object> stringMap(Map<?, ?> source) {
        Map<String, Object> result = new java.util.HashMap<>();
        source.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }
}

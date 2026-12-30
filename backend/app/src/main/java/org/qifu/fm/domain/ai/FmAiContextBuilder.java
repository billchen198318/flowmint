package org.qifu.fm.domain.ai;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.qifu.base.exception.ServiceException;
import org.qifu.fm.domain.runtime.FmTaskFieldPolicyValidator;
import org.qifu.fm.dto.view.FmTaskActionView;
import org.qifu.fm.dto.view.FmTaskDetailView;
import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Component
public class FmAiContextBuilder {

	private static final Set<String> CONTAINER_TYPES = Set.of(
			"container", "columns", "fieldset", "panel", "table", "tabs",
			"well", "datagrid", "editgrid");
	private static final Set<String> EXCLUDED_TYPES = Set.of(
			"file", "password", "hidden", "button", "htmlelement", "content");
	private static final Set<String> SENSITIVE_KEY_PARTS = Set.of(
			"password", "passwd", "secret", "token", "apikey", "api_key",
			"authorization", "cookie", "sql", "script", "credential");

	private final ObjectMapper objectMapper;

	public FmAiContextBuilder(ObjectMapper objectMapper) {
		this.objectMapper = objectMapper;
	}

	public ObjectNode build(FmTaskDetailView detail) throws ServiceException {
		if (detail == null || detail.task() == null) {
			throw new ServiceException("AI Context 缺少 Task 資料");
		}
		ObjectNode context = objectMapper.createObjectNode();
		ObjectNode process = context.putObject("process");
		process.put("name", safe(detail.task().processName(), 300));
		process.put("documentNumber", safe(detail.task().documentNumber(), 200));
		process.put("currentTask", safe(detail.task().taskName(), 300));
		ObjectNode applicant = context.putObject("applicant");
		applicant.put("account", safe(detail.task().ownerAccount(), 100));
		ArrayNode form = context.putArray("form");
		JsonNode schema = parseSchema(detail.schemaContent());
		if (StringUtils.isNotBlank(detail.fieldPolicy())) {
			JsonNode policy = new FmTaskFieldPolicyValidator(objectMapper).parsePolicy(detail.fieldPolicy());
			collectComponents(schema.path("components"), detail.formData(), form, "", policy, "");
		}
		ArrayNode history = context.putArray("history");
		if (detail.actions() != null) {
			int first = Math.max(0, detail.actions().size() - 50);
			for (FmTaskActionView action : detail.actions().subList(first, detail.actions().size())) {
				ObjectNode item = history.addObject();
				item.put("action", safe(action.actionType(), 100));
				item.put("actor", safe(action.actorAccount(), 100));
				item.put("comment", safe(action.comment(), 2000));
				item.put("reason", safe(action.reason(), 2000));
				if (action.actionDate() != null) {
					item.put("actionDate", action.actionDate().toInstant().toString());
				}
			}
		}
		return context;
	}

	void collectComponents(JsonNode components, Map<String, Object> data,
			ArrayNode output, String prefix, JsonNode policy, String gridPath) {
		if (!components.isArray()) {
			return;
		}
		for (JsonNode component : components) {
			String type = StringUtils.lowerCase(component.path("type").asText());
			String key = component.path("key").asText();
			if (excluded(component, type, key) || (StringUtils.isNotBlank(key)
					&& !visible(policy, gridPath, prefix, key))) {
				continue;
			}
			JsonNode nested = component.path("components");
			if (nested.isArray() || CONTAINER_TYPES.contains(type)) {
				collectNested(component, data, output, prefix, key, policy, gridPath);
				continue;
			}
			if (StringUtils.isBlank(key) || data == null || !data.containsKey(key)) {
				continue;
			}
			ObjectNode field = output.addObject();
			field.put("label", safe(component.path("label").asText(key), 300));
			field.put("key", prefix + key);
			field.set("value", safeValue(objectMapper.valueToTree(data.get(key))));
		}
	}

	private void collectNested(JsonNode component, Map<String, Object> data,
			ArrayNode output, String prefix, String key, JsonNode policy, String gridPath) {
		String type = StringUtils.lowerCase(component.path("type").asText());
		if (Set.of("datagrid", "editgrid").contains(type)) {
			collectGrid(component, data, output, prefix, key, policy, gridPath);
			return;
		}
		Map<String, Object> nestedData = data;
		if ("container".equals(type)) {
			if (StringUtils.isBlank(key) || data == null || !(data.get(key) instanceof Map<?, ?> values)) {
				return;
			}
			nestedData = stringKeyMap(values);
			prefix += key + ".";
		}
		JsonNode nested = component.path("components");
		if (nested.isArray()) {
			collectComponents(nested, nestedData, output, prefix, policy, gridPath);
		}
		for (JsonNode column : component.path("columns")) {
			collectComponents(column.path("components"), nestedData, output, prefix, policy, gridPath);
		}
		for (JsonNode row : component.path("rows")) {
			for (JsonNode cell : row) {
				collectComponents(cell.path("components"), nestedData, output, prefix, policy, gridPath);
			}
		}
	}

	private void collectGrid(JsonNode component, Map<String, Object> data,
			ArrayNode output, String prefix, String key, JsonNode policy, String gridPath) {
		if (StringUtils.isBlank(key) || data == null || !(data.get(key) instanceof Iterable<?> rows)) {
			return;
		}
		ArrayNode safeRows = objectMapper.createArrayNode();
		int count = 0;
		for (Object row : rows) {
			if (count++ >= 100) {
				break;
			}
			if (!(row instanceof Map<?, ?> values)) {
				continue;
			}
			ArrayNode fields = objectMapper.createArrayNode();
			collectComponents(component.path("components"), stringKeyMap(values), fields, "", policy,
					gridPath + prefix + key + "[].");
			ObjectNode safeRow = safeRows.addObject();
			for (JsonNode field : fields) {
				safeRow.set(field.path("key").asText(), field.path("value"));
			}
		}
		ObjectNode field = output.addObject();
		field.put("label", safe(component.path("label").asText(key), 300));
		field.put("key", prefix + key);
		field.set("value", safeRows);
	}

	private Map<String, Object> stringKeyMap(Map<?, ?> values) {
		Map<String, Object> result = new java.util.HashMap<>();
		values.forEach((key, value) -> {
			if (key instanceof String name) {
				result.put(name, value);
			}
		});
		return result;
	}

	private boolean visible(JsonNode policy, String gridPath, String prefix, String key) {
		JsonNode fields = policy.path("fields");
		String fallback = policy.path("default").asString("READ");
		String flat = fields.path(gridPath + key).asString(fallback);
		String qualified = fields.path(gridPath + prefix + key).asString(flat);
		return readable(flat) && readable(qualified);
	}

	private boolean readable(String access) {
		return "READ".equalsIgnoreCase(access) || "EDIT".equalsIgnoreCase(access);
	}

	private boolean excluded(JsonNode component, String type, String key) {
		if (component.path("hidden").asBoolean(false) || EXCLUDED_TYPES.contains(type)) {
			return true;
		}
		String normalized = StringUtils.defaultString(key).toLowerCase(Locale.ROOT);
		return SENSITIVE_KEY_PARTS.stream().anyMatch(normalized::contains);
	}

	private JsonNode safeValue(JsonNode value) {
		if (value == null || value.isNull()) {
			return objectMapper.nullNode();
		}
		if (value.isTextual()) {
			return objectMapper.getNodeFactory().textNode(safe(value.asText(), 4000));
		}
		if (value.isArray()) {
			ArrayNode result = objectMapper.createArrayNode();
			int count = 0;
			for (JsonNode item : value) {
				if (count++ >= 100) {
					break;
				}
				result.add(safeValue(item));
			}
			return result;
		}
		return value.isObject() ? objectMapper.nullNode() : value;
	}

	private JsonNode parseSchema(String schemaContent) throws ServiceException {
		try {
			JsonNode schema = objectMapper.readTree(schemaContent);
			if (schema == null || !schema.isObject()) {
				throw new ServiceException("AI Context 表單 Schema 無效");
			}
			return schema;
		} catch (JacksonException exception) {
			throw new ServiceException("AI Context 表單 Schema 無效");
		}
	}

	private String safe(String value, int maxLength) {
		return StringUtils.abbreviate(StringUtils.defaultString(value), maxLength);
	}
}

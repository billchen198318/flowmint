package org.qifu.fm.domain.workflow;

import java.io.StringReader;
import java.util.Set;
import java.util.HashSet;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Map;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;

import org.apache.commons.lang3.StringUtils;
import org.flowable.bpmn.converter.BpmnXMLConverter;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.EndEvent;
import org.flowable.bpmn.model.ExclusiveGateway;
import org.flowable.bpmn.model.FlowNode;
import org.flowable.bpmn.model.InclusiveGateway;
import org.flowable.bpmn.model.ParallelGateway;
import org.flowable.bpmn.model.SequenceFlow;
import org.flowable.bpmn.model.StartEvent;
import org.qifu.base.exception.ServiceException;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

public class FmBpmnDesignValidator {

    private static final String BPMN_NAMESPACE =
            "http://www.omg.org/spec/BPMN/20100524/MODEL";

    private static final String FLOWMINT_NAMESPACE =
            "https://flowmint.qifu.org/schema/bpmn";

    private static final Set<String> FORBIDDEN_SERVICE_TASK_ATTRIBUTES = Set.of(
            "class", "delegateExpression", "expression", "type", "resultVariable",
            "script", "scriptFormat");

    private static final Set<String> ALLOWED_DATA_ACTION_ATTRIBUTES = Set.of(
            "taskType", "actionCode", "actionVersion", "requestMapping",
            "responseMapping");

    private static final Set<String> PROCESS_CONTEXT_NAMES = Set.of(
            "tenantId", "processDefId", "processVersionNo", "initiatorAccount",
            "businessKey", "processInstanceId");

    private static final Pattern MAPPING_PATH = Pattern.compile(
            "[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)*");

    private static final Pattern ACTION_CODE = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,99}");

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private static final Set<String> ALLOWED_BPMN_ELEMENTS = Set.of(
            "definitions", "process", "documentation",
            "startEvent", "endEvent", "userTask", "serviceTask",
            "exclusiveGateway", "inclusiveGateway", "parallelGateway",
            "sequenceFlow", "conditionExpression", "incoming", "outgoing");

    private static final String FIELD =
            "flowmintFormData\\.[A-Za-z][A-Za-z0-9_]*";

    private static final String VALUE =
            "(?:-?\\d+(?:\\.\\d+)?|true|false|\"(?:\\\\.|[^\"\\\\])*\")";

    private static final String TERM =
            FIELD + "\\s*(?:==|!=|>=|<=|>|<)\\s*" + VALUE;

    private static final Pattern CONDITION = Pattern.compile(
            "^\\$\\{\\s*" + TERM + "(?:\\s*(?:&&|\\|\\|)\\s*" + TERM
                    + ")*\\s*}$");

    private static final Pattern QUOTED_VALUE = Pattern.compile("\"(?:\\\\.|[^\"\\\\])*\"");

    private static final Pattern FIELD_REFERENCE = Pattern.compile(
            "flowmintFormData\\.([A-Za-z][A-Za-z0-9_]*)");

    public void validate(String xml, String expectedProcessKey) throws ServiceException {
        validate(xml, expectedProcessKey, false);
    }

    public void validateDraft(String xml, String expectedProcessKey, boolean allowGroovy)
            throws ServiceException {
        validate(xml, expectedProcessKey, allowGroovy);
    }

    private void validate(String xml, String expectedProcessKey, boolean allowGroovy) throws ServiceException {
        if (StringUtils.isAnyBlank(xml, expectedProcessKey)) {
            throw new ServiceException("BPMN XML 與流程代碼不可空白");
        }
        try {
            assertElementWhitelist(xml, allowGroovy);
            XMLStreamReader reader = inputFactory().createXMLStreamReader(new StringReader(xml));
            BpmnModel model = new BpmnXMLConverter().convertToBpmnModel(reader);
            if (model.getProcesses().size() != 1
                    || !expectedProcessKey.equals(model.getMainProcess().getId())) {
                throw new ServiceException(
                        "BPMN 必須只有一個 Process，且 Process ID 必須等於流程代碼 "
                                + expectedProcessKey);
            }
            validateGateways(model);
            validateAllConditions(model);
            validateConnectivity(model);
        } catch (ServiceException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ServiceException("BPMN XML 驗證失敗：" + exception.getMessage());
        }
    }

    public Set<String> referencedFormFields(String xml) throws ServiceException {
        if (StringUtils.isBlank(xml)) {
            throw new ServiceException("BPMN XML 不可為空");
        }
        Set<String> fields = new HashSet<>();
        try {
            XMLStreamReader reader = inputFactory().createXMLStreamReader(new StringReader(xml));
            while (reader.hasNext()) {
                if (reader.next() != XMLStreamConstants.START_ELEMENT
                        || !BPMN_NAMESPACE.equals(reader.getNamespaceURI())
                        || !"conditionExpression".equals(reader.getLocalName())) {
                    continue;
                }
                Matcher matcher = FIELD_REFERENCE.matcher(reader.getElementText());
                while (matcher.find()) {
                    fields.add(matcher.group(1));
                }
            }
            reader.close();
        } catch (Exception exception) {
            throw new ServiceException("BPMN 條件欄位解析失敗：" + exception.getMessage());
        }
        return Set.copyOf(fields);
    }

    private void assertElementWhitelist(String xml, boolean allowGroovy) throws Exception {
        XMLStreamReader reader = inputFactory().createXMLStreamReader(new StringReader(xml));
        while (reader.hasNext()) {
            if (reader.next() != XMLStreamConstants.START_ELEMENT) {
                continue;
            }
            if (BPMN_NAMESPACE.equals(reader.getNamespaceURI())
                    && !ALLOWED_BPMN_ELEMENTS.contains(reader.getLocalName())) {
                throw new ServiceException(
                        "流程設計不允許 BPMN 元件：" + reader.getLocalName());
            }
            if (BPMN_NAMESPACE.equals(reader.getNamespaceURI())
                    && "serviceTask".equals(reader.getLocalName())) {
                String taskType = flowmintAttribute(reader, "taskType");
                if (allowGroovy && "GROOVY".equals(taskType)) {
                    validateGroovyDraftTask(reader);
                } else {
                    validateDataActionTask(reader);
                }
            }
            if (BPMN_NAMESPACE.equals(reader.getNamespaceURI())
                    && "userTask".equals(reader.getLocalName())) {
                validateUserTask(reader);
            }
            if (BPMN_NAMESPACE.equals(reader.getNamespaceURI())
                    && "startEvent".equals(reader.getLocalName())) {
                validateStartEvent(reader);
            }
            String namespace = StringUtils.defaultString(reader.getNamespaceURI());
            if (!namespace.isEmpty()
                    && !BPMN_NAMESPACE.equals(namespace)
                    && !namespace.startsWith("http://www.omg.org/spec/BPMN/20100524/DI")
                    && !namespace.startsWith("http://www.omg.org/spec/DD/20100524/")) {
                throw new ServiceException("流程設計不允許擴充元件命名空間：" + namespace);
            }
        }
    }

    private void validateUserTask(XMLStreamReader reader) throws ServiceException {
        String nodeId = StringUtils.defaultIfBlank(reader.getAttributeValue(null, "id"), "User Task");
        for (int index = 0; index < reader.getAttributeCount(); index++) {
            String namespace = StringUtils.defaultString(reader.getAttributeNamespace(index));
            String name = reader.getAttributeLocalName(index);
            if (!namespace.isEmpty() || !Set.of("id", "name").contains(name)) {
                throw new ServiceException("User Task " + nodeId
                        + " contains unsupported attribute: " + name);
            }
        }
    }

    private void validateStartEvent(XMLStreamReader reader) throws ServiceException {
        for (int index = 0; index < reader.getAttributeCount(); index++) {
            String namespace = StringUtils.defaultString(reader.getAttributeNamespace(index));
            String name = reader.getAttributeLocalName(index);
            if (!namespace.isEmpty() || !Set.of("id", "name").contains(name)) {
                throw new ServiceException("Start Event contains unsupported attribute: " + name);
            }
        }
    }

    private void validateDataActionTask(XMLStreamReader reader) throws ServiceException {
        String nodeId = StringUtils.defaultIfBlank(
                reader.getAttributeValue(null, "id"), "未命名 Service Task");
        for (int index = 0; index < reader.getAttributeCount(); index++) {
            String namespace = StringUtils.defaultString(
                    reader.getAttributeNamespace(index));
            String name = reader.getAttributeLocalName(index);
            if (FORBIDDEN_SERVICE_TASK_ATTRIBUTES.contains(name)) {
                throw new ServiceException(
                        "Data Action Task「" + nodeId + "」不允許執行屬性："
                                + name);
            }
            if (!namespace.isEmpty() && !FLOWMINT_NAMESPACE.equals(namespace)) {
                throw new ServiceException("Data Action Task「" + nodeId
                        + "」不允許擴充屬性命名空間：" + namespace);
            }
            if (FLOWMINT_NAMESPACE.equals(namespace)
                    && !ALLOWED_DATA_ACTION_ATTRIBUTES.contains(name)) {
                throw new ServiceException("Data Action Task「" + nodeId
                        + "」不允許 FlowMint 屬性：" + name);
            }
        }
        String taskType = flowmintAttribute(reader, "taskType");
        if (!"DATA_ACTION".equals(taskType)) {
            throw new ServiceException(
                    "Service Task「" + nodeId + "」只允許 FlowMint DATA_ACTION 類型");
        }
        String actionCode = flowmintAttribute(reader, "actionCode");
        if (!ACTION_CODE.matcher(StringUtils.defaultString(actionCode)).matches()) {
            throw new ServiceException(
                    "Data Action Task「" + nodeId + "」必須設定合法 Action Code");
        }
        positiveInteger(nodeId, "actionVersion",
                flowmintAttribute(reader, "actionVersion"), 1, Integer.MAX_VALUE);
        validateMapping(nodeId, "requestMapping",
                flowmintAttribute(reader, "requestMapping"), false);
        validateMapping(nodeId, "responseMapping",
                flowmintAttribute(reader, "responseMapping"), true);
    }

    private void validateGroovyDraftTask(XMLStreamReader reader) throws ServiceException {
        String bindingId = flowmintAttribute(reader, "bindingId");
        if (bindingId == null || !bindingId.matches("[A-Za-z][A-Za-z0-9_-]{0,99}")) {
            throw new ServiceException("Groovy 草稿必須設定合法 bindingId");
        }
        for (int index = 0; index < reader.getAttributeCount(); index++) {
            String namespace = StringUtils.defaultString(reader.getAttributeNamespace(index));
            String name = reader.getAttributeLocalName(index);
            if (FORBIDDEN_SERVICE_TASK_ATTRIBUTES.contains(name)
                    || !namespace.isEmpty() && !FLOWMINT_NAMESPACE.equals(namespace)
                    || FLOWMINT_NAMESPACE.equals(namespace) && !Set.of("taskType", "bindingId").contains(name)
                    || namespace.isEmpty() && !Set.of("id", "name").contains(name)) {
                throw new ServiceException("Groovy 草稿不允許執行或未知屬性：" + name);
            }
        }
    }

    private String flowmintAttribute(XMLStreamReader reader, String name) {
        return reader.getAttributeValue(FLOWMINT_NAMESPACE, name);
    }

    private void positiveInteger(String nodeId, String name, String value,
            int minimum, int maximum) throws ServiceException {
        try {
            int parsed = Integer.parseInt(value);
            if (parsed < minimum || parsed > maximum) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException exception) {
            throw new ServiceException("Data Action Task「" + nodeId + "」的 " + name
                    + " 必須介於 " + minimum + " 與 " + maximum + " 之間");
        }
    }

    private void validateMapping(String nodeId, String name, String value,
            boolean response) throws ServiceException {
        try {
            Map<String, Object> mapping = OBJECT_MAPPER.readValue(
                    StringUtils.defaultIfBlank(value, "{}"),
                    new TypeReference<Map<String, Object>>() { });
            for (Map.Entry<String, Object> entry : mapping.entrySet()) {
                if (StringUtils.isBlank(entry.getKey()) || !(entry.getValue() instanceof String target)
                        || StringUtils.isBlank(target)) {
                    throw new IllegalArgumentException();
                }
                if (response && (!target.startsWith("FORM_DATA.")
                        || !validPath(target.substring("FORM_DATA.".length())))) {
                    throw new IllegalArgumentException();
                }
                if (!response && !validRequestSource(target)) {
                    throw new IllegalArgumentException();
                }
            }
        } catch (Exception exception) {
            throw new ServiceException("Data Action Task「" + nodeId + "」的 " + name
                    + " 不是受支援的 JSON mapping");
        }
    }

    private boolean validRequestSource(String source) {
        if (source.startsWith("FORM_DATA.")) {
            return validPath(source.substring("FORM_DATA.".length()));
        }
        if (source.startsWith("PROCESS_CONTEXT.")) {
            return PROCESS_CONTEXT_NAMES.contains(
                    source.substring("PROCESS_CONTEXT.".length()));
        }
        return source.startsWith("CONSTANT:");
    }

    private boolean validPath(String path) {
        return MAPPING_PATH.matcher(path).matches();
    }

    private XMLInputFactory inputFactory() {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty("javax.xml.stream.isSupportingExternalEntities", false);
        return factory;
    }

    private void validateGateways(BpmnModel model) throws ServiceException {
        for (FlowNode gateway : model.getMainProcess().findFlowElementsOfType(
                ExclusiveGateway.class)) {
            validateGateway(gateway, ((ExclusiveGateway) gateway).getDefaultFlow());
        }
        for (FlowNode gateway : model.getMainProcess().findFlowElementsOfType(
                InclusiveGateway.class)) {
            validateGateway(gateway, ((InclusiveGateway) gateway).getDefaultFlow());
        }
        for (ParallelGateway gateway : model.getMainProcess().findFlowElementsOfType(
                ParallelGateway.class)) {
            for (SequenceFlow flow : gateway.getOutgoingFlows()) {
                if (StringUtils.isNotBlank(flow.getConditionExpression())) {
                    throw new ServiceException(
                            "Parallel Gateway 的 Sequence Flow 不可設定條件：" + label(flow));
                }
            }
        }
    }

    private void validateConnectivity(BpmnModel model) throws ServiceException {
        List<StartEvent> starts = model.getMainProcess().findFlowElementsOfType(StartEvent.class);
        List<EndEvent> ends = model.getMainProcess().findFlowElementsOfType(EndEvent.class);
        if (starts.size() != 1 || ends.isEmpty()) {
            throw new ServiceException("BPMN 必須有一個 Start Event 與至少一個 End Event");
        }
        List<FlowNode> nodes = model.getMainProcess().findFlowElementsOfType(FlowNode.class);
        // Report a missing connection at the task before reporting unreachable endpoints.
        for (FlowNode node : nodes) {
            if (node instanceof StartEvent || node instanceof EndEvent) {
                continue;
            }
            if (node.getIncomingFlows().isEmpty()) {
                throw new ServiceException("BPMN 節點缺少輸入連線：" + label(node));
            }
            if (node.getOutgoingFlows().isEmpty()) {
                throw new ServiceException("BPMN 節點缺少輸出連線：" + label(node));
            }
        }
        Set<String> fromStart = reachableFrom(List.of(starts.getFirst()), false);
        Set<String> toEnd = reachableFrom(ends, true);
        for (FlowNode node : nodes) {
            if (!fromStart.contains(node.getId()) || !toEnd.contains(node.getId())) {
                throw new ServiceException("BPMN 節點未連通 Start Event 與 End Event："
                        + label(node));
            }
        }
    }

    private Set<String> reachableFrom(List<? extends FlowNode> origins, boolean reverse) {
        Set<String> visited = new HashSet<>();
        Deque<FlowNode> pending = new ArrayDeque<>(origins);
        while (!pending.isEmpty()) {
            FlowNode node = pending.removeFirst();
            if (!visited.add(node.getId())) {
                continue;
            }
            List<SequenceFlow> flows = reverse ? node.getIncomingFlows() : node.getOutgoingFlows();
            for (SequenceFlow flow : flows) {
                FlowNode next = reverse ? (FlowNode) flow.getSourceFlowElement()
                        : (FlowNode) flow.getTargetFlowElement();
                if (next != null && !visited.contains(next.getId())) {
                    pending.addLast(next);
                }
            }
        }
        return visited;
    }

    private void validateAllConditions(BpmnModel model) throws ServiceException {
        for (SequenceFlow flow : model.getMainProcess().findFlowElementsOfType(
                SequenceFlow.class)) {
            String expression = StringUtils.trimToEmpty(flow.getConditionExpression());
            if (!expression.isEmpty() && (!CONDITION.matcher(expression).matches()
                    || hasMixedLogicalOperators(expression))) {
                throw new ServiceException(
                        "Sequence Flow「" + label(flow) + "」條件不是受控表單欄位格式");
            }
        }
    }

    private void validateGateway(FlowNode gateway, String defaultFlowId)
            throws ServiceException {
        if (gateway.getOutgoingFlows().size() <= 1) {
            return;
        }
        if (StringUtils.isBlank(defaultFlowId)) {
            throw new ServiceException("Gateway「" + label(gateway) + "」必須設定 Default Flow");
        }
        for (SequenceFlow flow : gateway.getOutgoingFlows()) {
            String expression = StringUtils.trimToEmpty(flow.getConditionExpression());
            if (flow.getId().equals(defaultFlowId)) {
                if (!expression.isEmpty()) {
                    throw new ServiceException(
                            "Default Flow「" + label(flow) + "」不可同時設定條件");
                }
                continue;
            }
            if (!CONDITION.matcher(expression).matches()
                    || hasMixedLogicalOperators(expression)) {
                throw new ServiceException(
                        "Sequence Flow「" + label(flow) + "」條件不是受控表單欄位格式");
            }
        }
    }

    private boolean hasMixedLogicalOperators(String expression) {
        String withoutQuotedValues = QUOTED_VALUE.matcher(expression).replaceAll("\"\"");
        return withoutQuotedValues.contains("&&") && withoutQuotedValues.contains("||");
    }

    private String label(org.flowable.bpmn.model.FlowElement element) {
        return StringUtils.defaultIfBlank(element.getName(), element.getId());
    }
}

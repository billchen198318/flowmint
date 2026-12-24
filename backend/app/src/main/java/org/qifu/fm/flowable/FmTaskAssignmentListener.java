package org.qifu.fm.flowable;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.flowable.common.engine.api.FlowableException;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.task.service.delegate.DelegateTask;
import org.flowable.task.service.delegate.TaskListener;
import org.qifu.base.exception.ServiceException;
import org.qifu.fm.domain.resolver.IFmAssignmentResolverService;
import org.qifu.fm.domain.incident.FmAssignmentIncidentRecorder;
import org.qifu.fm.domain.notification.FmNotificationPublisher;
import org.qifu.fm.dto.command.FmAssignmentSnapshotCommand;
import org.qifu.fm.dto.view.FmResolverCandidateView;
import org.qifu.fm.dto.view.FmResolverPreviewView;
import org.qifu.fm.entity.FmTaskAssignmentRule;
import org.qifu.fm.entity.FmTaskAction;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.logic.IFmRuntimeAuditLogicService;
import org.qifu.fm.service.IFmTaskAssignmentRuleService;
import org.qifu.fm.service.IFmTaskPolicyService;
import org.qifu.fm.service.IFmTaskActionService;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

@Component("fmTaskAssignmentListener")
public class FmTaskAssignmentListener implements TaskListener {

    public static final String VARIABLE_TENANT_ID = "flowmintTenantId";
    public static final String VARIABLE_PROCESS_DEF_ID = "flowmintProcessDefId";
    public static final String VARIABLE_PROCESS_VERSION_NO = "flowmintProcessVersionNo";
    public static final String VARIABLE_INITIATOR_ACCOUNT = "flowmintInitiatorAccount";
    public static final String VARIABLE_INITIATOR_ORG_UNIT_ID =
            "flowmintInitiatorOrgUnitId";
    public static final String VARIABLE_FORM_DATA = "flowmintFormData";
    public static final String VARIABLE_FORM_DATA_ID = "flowmintFormDataId";
    public static final String VARIABLE_MI_READY = "flowmintMiReady";
    public static final String VARIABLE_MI_ACCOUNTS = "flowmintMiAccounts";
    public static final String VARIABLE_MI_CANDIDATES = "flowmintMiCandidates";
    public static final String VARIABLE_MI_TASK_KEY = "flowmintMiTaskKey";
    public static final String VARIABLE_MI_ERROR = "flowmintMiError";

    private final IFmTaskAssignmentRuleService assignmentRuleService;
    private final IFmTaskPolicyService taskPolicyService;
    private final IFmAssignmentResolverService assignmentResolverService;
    private final IFmRuntimeAuditLogicService runtimeAuditService;
    private final ObjectMapper objectMapper;
    private final FmAssignmentIncidentRecorder incidentRecorder;
    private final FmNotificationPublisher notificationPublisher;
    private final IFmTaskActionService taskActionService;
    private final FmLeaveAssignment leaveAssignment;

    public FmTaskAssignmentListener(
            IFmTaskAssignmentRuleService assignmentRuleService,
            IFmTaskPolicyService taskPolicyService,
            IFmAssignmentResolverService assignmentResolverService,
            IFmRuntimeAuditLogicService runtimeAuditService,
            FmAssignmentIncidentRecorder incidentRecorder,
            FmNotificationPublisher notificationPublisher,
            IFmTaskActionService taskActionService,
            FmLeaveAssignment leaveAssignment,
            ObjectMapper objectMapper) {
        this.assignmentRuleService = assignmentRuleService;
        this.taskPolicyService = taskPolicyService;
        this.assignmentResolverService = assignmentResolverService;
        this.runtimeAuditService = runtimeAuditService;
        this.incidentRecorder = incidentRecorder;
        this.notificationPublisher = notificationPublisher;
        this.taskActionService = taskActionService;
        this.leaveAssignment = leaveAssignment;
        this.objectMapper = objectMapper;
    }

    @Override
    public void notify(DelegateTask task) {
        try {
            RuntimeContext context = context(task);
            FmTaskPolicy policy = policy(context, task.getTaskDefinitionKey());
            applyDueDate(task, policy);
            if ("APPLICANT_CORRECTION".equals(policy.getAssignmentMode())) {
                Date now = new Date();
                task.setAssignee(context.initiatorAccount());
                runtimeAuditService.recordAssignmentSnapshot(
                        new FmAssignmentSnapshotCommand(
                                context.tenantId(), context.formDataId(),
                                task.getProcessInstanceId(), task.getId(),
                                task.getTaskDefinitionKey(), "APPLICANT",
                                context.initiatorAccount(), context.initiatorOrgUnitId(),
                                "{\"source\":\"FORM_OWNER\"}", "ASSIGNEE", List.of()),
                        now);
                notificationPublisher.taskAssigned(
                        context.tenantId(), task.getId(), task.getName(),
                        List.of(context.initiatorAccount()),
                        context.initiatorAccount(), now);
                return;
            }
            boolean multiInstance = "ALL".equals(policy.getAssignmentMode())
                    || "SEQUENTIAL".equals(policy.getAssignmentMode());
            ResolvedAssignment resolved = multiInstance
                    && task.getVariable(VARIABLE_MI_CANDIDATES) != null
                    ? savedMultiInstanceAssignment(task)
                    : resolveAssignment(context, task.getTaskDefinitionKey(), policy,
                            task.getProcessInstanceId(), false);
            Date now = new Date();
            Map<String, String> grants = new LinkedHashMap<>();
            Map<String, String> replacements = assignAtCreation(task, context, policy,
                    resolved, now, grants);
            String path = resolved.resolutionContext();
            if (!replacements.isEmpty()) {
                path = objectMapper.writeValueAsString(Map.of("original", objectMapper.readTree(path),
                        "leaveAssignees", replacements, "delegationIds", grants));
            }
            runtimeAuditService.recordAssignmentSnapshot(
                    new FmAssignmentSnapshotCommand(
                            context.tenantId(),
                            context.formDataId(),
                            task.getProcessInstanceId(),
                            task.getId(),
                            task.getTaskDefinitionKey(),
                            resolved.resolverType(),
                            context.initiatorAccount(),
                            context.initiatorOrgUnitId(),
                            path,
                            "CANDIDATE".equals(policy.getAssignmentMode())
                                    ? "CANDIDATE" : "ASSIGNEE",
                            resolved.candidates(), replacements),
                    now);
            notificationPublisher.taskAssigned(
                    context.tenantId(), task.getId(), task.getName(),
                    assignmentNotificationRecipients(task, policy, resolved.accounts().stream()
                            .map(a -> replacements.getOrDefault(a, a))
                            .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new))),
                    context.initiatorAccount(), now);
        } catch (ServiceException exception) {
            RuntimeContext context = context(task);
            String incidentId = incidentRecorder.record(
                    new FmAssignmentIncidentRecorder.IncidentCommand(
                            context.tenantId(), task.getProcessInstanceId(), task.getId(),
                            task.getTaskDefinitionKey(), "ASSIGNMENT",
                            "RESOLVER_FAILED", exception.getMessage(),
                            objectMapper.writeValueAsString(Map.of(
                                    "processDefId", context.processDefId(),
                                    "processVersionNo", context.versionNo(),
                                    "initiatorAccount", context.initiatorAccount())),
                            context.initiatorAccount(), new Date()));
            task.setCategory("FLOWMINT_INCIDENT:" + incidentId);
        }
    }

    public List<String> multiInstanceAccounts(
            DelegateExecution execution, String taskDefKey) {
        if (taskDefKey.equals(execution.getVariable(VARIABLE_MI_TASK_KEY))
                && execution.getVariable(VARIABLE_MI_ACCOUNTS) instanceof List<?> saved) {
            return saved.stream().map(String::valueOf).toList();
        }
        try {
            RuntimeContext context = context(execution);
            FmTaskPolicy policy = policy(context, taskDefKey);
            return List.copyOf(resolveAssignment(context, taskDefKey, policy,
                    execution.getProcessInstanceId(), true).accounts());
        } catch (ServiceException exception) {
            throw new FlowableException("FlowMint Multi-instance 指派失敗："
                    + exception.getMessage(), exception);
        }
    }

    private ResolvedAssignment savedMultiInstanceAssignment(DelegateTask task)
            throws ServiceException {
        if (!task.getTaskDefinitionKey().equals(task.getVariable(VARIABLE_MI_TASK_KEY))
                || !(task.getVariable(VARIABLE_MI_ACCOUNTS) instanceof List<?> saved)
                || saved.isEmpty()) {
            throw new ServiceException("Multi-instance 簽核人清單不存在");
        }
        Set<String> accounts = new LinkedHashSet<>();
        for (Object value : saved) {
            if (!(value instanceof String account) || StringUtils.isBlank(account)) {
                throw new ServiceException("Multi-instance 簽核人清單格式不正確");
            }
            accounts.add(account);
        }
        Object savedCandidates = task.getVariable(VARIABLE_MI_CANDIDATES);
        if (!(savedCandidates instanceof List<?> values)) {
            throw new ServiceException("Multi-instance 簽核人快照不存在");
        }
        List<FmResolverCandidateView> candidates = new ArrayList<>();
        Map<String, Set<String>> groups = new LinkedHashMap<>();
        for (Object value : values) {
            if (!(value instanceof Map<?, ?> candidate)
                    || !(candidate.get("account") instanceof String account)
                    || !accounts.contains(account)) {
                throw new ServiceException("Multi-instance 簽核人快照格式不正確");
            }
            if (candidate.get("groups") instanceof List<?> ids) {
                for (Object id : ids) {
                    if (id instanceof String group) {
                        groups.computeIfAbsent(account, key -> new LinkedHashSet<>()).add(group);
                    }
                }
            }
            candidates.add(new FmResolverCandidateView(
                    (String) candidate.get("employeeId"), account,
                    (String) candidate.get("displayName")));
        }
        return new ResolvedAssignment(accounts, candidates, "MULTI_INSTANCE_SNAPSHOT",
                objectMapper.writeValueAsString(Map.of("source", "preflight",
                        "accounts", accounts)), groups);
    }

    public void prepareMultiInstance(DelegateExecution execution, String taskDefKey) {
        execution.setVariable(VARIABLE_MI_TASK_KEY, taskDefKey);
        execution.setVariable(VARIABLE_MI_ACCOUNTS, null);
        execution.setVariable(VARIABLE_MI_CANDIDATES, null);
        try {
            RuntimeContext context = context(execution);
            FmTaskPolicy policy = policy(context, taskDefKey);
            ResolvedAssignment resolved = resolveAssignment(context, taskDefKey,
                    policy, execution.getProcessInstanceId(), true);
            List<String> accounts = List.copyOf(resolved.accounts());
            execution.setVariable(VARIABLE_MI_ACCOUNTS, accounts);
            execution.setVariable(VARIABLE_MI_CANDIDATES, resolved.candidates().stream()
                    .map(candidate -> {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("groups", List.copyOf(resolved.groups()
                                .getOrDefault(candidate.account(), Set.of())));
                        item.put("employeeId", candidate.employeeId());
                        item.put("account", candidate.account());
                        item.put("displayName", candidate.displayName());
                        return item;
                    }).toList());
            execution.setVariable(VARIABLE_MI_ERROR, "");
            execution.setVariable(VARIABLE_MI_READY, true);
        } catch (ServiceException exception) {
            execution.setVariable(VARIABLE_MI_ERROR, exception.getMessage());
            execution.setVariable(VARIABLE_MI_READY, false);
        }
    }

    private RuntimeContext context(DelegateTask task) throws ServiceException {
        String tenantId = stringVariable(task, VARIABLE_TENANT_ID);
        String processDefId = stringVariable(task, VARIABLE_PROCESS_DEF_ID);
        String initiatorAccount = stringVariable(task, VARIABLE_INITIATOR_ACCOUNT);
        String initiatorOrgUnitId = stringVariable(task, VARIABLE_INITIATOR_ORG_UNIT_ID);
        String formDataId = stringVariable(task, VARIABLE_FORM_DATA_ID);
        Object versionValue = task.getVariable(VARIABLE_PROCESS_VERSION_NO);
        if (StringUtils.isAnyBlank(
                tenantId, processDefId, initiatorAccount, formDataId)
                || versionValue == null) {
            throw new ServiceException("流程缺少 FlowMint Runtime 必要變數");
        }
        Integer versionNo;
        try {
            versionNo = Integer.valueOf(versionValue.toString());
        } catch (NumberFormatException exception) {
            throw new ServiceException("流程版本變數格式不正確");
        }
        Object formValue = task.getVariable(VARIABLE_FORM_DATA);
        Map<String, Object> formData = formValue instanceof Map<?, ?> map
                ? stringKeyMap(map) : Map.of();
        return new RuntimeContext(
                tenantId,
                processDefId,
                versionNo,
                initiatorAccount,
                initiatorOrgUnitId,
                formDataId,
                Map.of("form", formData));
    }

    private RuntimeContext context(DelegateExecution execution) throws ServiceException {
        String tenantId = stringVariable(execution, VARIABLE_TENANT_ID);
        String processDefId = stringVariable(execution, VARIABLE_PROCESS_DEF_ID);
        String initiatorAccount = stringVariable(execution, VARIABLE_INITIATOR_ACCOUNT);
        String initiatorOrgUnitId = stringVariable(
                execution, VARIABLE_INITIATOR_ORG_UNIT_ID);
        String formDataId = stringVariable(execution, VARIABLE_FORM_DATA_ID);
        Object versionValue = execution.getVariable(VARIABLE_PROCESS_VERSION_NO);
        if (StringUtils.isAnyBlank(tenantId, processDefId, initiatorAccount, formDataId)
                || versionValue == null) {
            throw new ServiceException("流程缺少 FlowMint Runtime 標準變數");
        }
        Integer versionNo;
        try {
            versionNo = Integer.valueOf(versionValue.toString());
        } catch (NumberFormatException exception) {
            throw new ServiceException("流程版本變數格式不正確");
        }
        Object formValue = execution.getVariable(VARIABLE_FORM_DATA);
        Map<String, Object> formData = formValue instanceof Map<?, ?> map
                ? stringKeyMap(map) : Map.of();
        return new RuntimeContext(tenantId, processDefId, versionNo,
                initiatorAccount, initiatorOrgUnitId, formDataId,
                Map.of("form", formData));
    }

    private FmTaskPolicy policy(RuntimeContext context, String taskDefKey)
            throws ServiceException {
        return taskPolicyService.findByVersion(
                context.tenantId(),
                context.processDefId(),
                context.versionNo()).stream()
                .filter(value -> taskDefKey.equals(value.getTaskDefKey()))
                .findFirst()
                .orElseThrow(() -> new ServiceException("找不到 User Task 派送政策"));
    }

    private ResolvedAssignment resolveAssignment(RuntimeContext context, String taskDefKey,
            FmTaskPolicy policy, String processInstanceId, boolean resolvingCollection)
            throws ServiceException {
        List<FmTaskAssignmentRule> rules = assignmentRuleService.findByVersion(
                context.tenantId(),
                context.processDefId(),
                context.versionNo()).stream()
                .filter(value -> taskDefKey.equals(value.getTaskDefKey()))
                .filter(value -> "ACTIVE".equals(value.getStatus()))
                .toList();
        if (rules.isEmpty()) {
            throw new ServiceException("找不到啟用中的簽核人規則");
        }
        Set<String> accounts = new LinkedHashSet<>();
        Map<String, FmResolverCandidateView> candidates = new java.util.LinkedHashMap<>();
        List<Map<String, Object>> resolutionPath = new ArrayList<>();
        Map<String, Set<String>> groups = new LinkedHashMap<>();
        boolean authorityChainComplete = false;
        for (FmTaskAssignmentRule rule : rules) {
            FmResolverPreviewView resolved = rules.size() == 1
                    && IFmAssignmentResolverService.shouldSkipOwnHead(rule, policy)
                    ? assignmentResolverService.resolve(rule, context.initiatorAccount(), context.variables(), policy)
                    : assignmentResolverService.resolve(rule, context.initiatorAccount(), context.variables());
            if (!"RESOLVED".equals(resolved.resultStatus())) {
                throw new ServiceException(resolved.message());
            }
            authorityChainComplete = rules.size() == 1 && resolved.authorityChainComplete();
            String group = "APPROVAL_GROUP".equals(rule.getResolverType())
                    ? objectMapper.readTree(StringUtils.defaultIfBlank(rule.getResolverConfig(), "{}"))
                            .path("approvalGroupId").asString("") : "";
            for (FmResolverCandidateView candidate : resolved.candidates()) {
                if (StringUtils.isNotBlank(candidate.account())) {
                    accounts.add(candidate.account());
                    if (!group.isBlank()) {
                        groups.computeIfAbsent(candidate.account(), key -> new LinkedHashSet<>()).add(group);
                    }
                    candidates.putIfAbsent(candidate.account(), candidate);
                }
            }
            Map<String, Object> pathItem = new java.util.LinkedHashMap<>();
            pathItem.put("ruleSeq", rule.getRuleSeq());
            pathItem.put("resolverType", rule.getResolverType());
            pathItem.put("accounts", resolved.candidates().stream()
                    .map(FmResolverCandidateView::account).toList());
            resolutionPath.add(pathItem);
        }
        if (accounts.isEmpty()) {
            throw new ServiceException("簽核人規則沒有解析出有效帳號");
        }
        // Only a resolved authority chain can be exhausted by prior approvals.
        boolean allowCompletedChain = resolvingCollection
                && "SEQUENTIAL".equals(policy.getAssignmentMode())
                && "SKIP_ALREADY_APPROVED".equals(policy.getDuplicatePolicy())
                && authorityChainComplete
                && "APPROVAL_AUTHORITY".equals(rules.getFirst().getResolverType())
                && StringUtils.isBlank(rules.getFirst().getFallbackConfig())
                && StringUtils.isNotBlank(processInstanceId)
                && !accounts.contains(context.initiatorAccount());
        applySelfApprovalPolicy(policy, context.initiatorAccount(), accounts, candidates);
        applyDuplicatePolicy(policy, context.tenantId(), processInstanceId,
                accounts, candidates);
        if (accounts.isEmpty() && !allowCompletedChain) {
            throw new ServiceException("套用自簽與重複簽核政策後沒有可指派的簽核人");
        }
        String resolverType = rules.size() == 1
                ? rules.getFirst().getResolverType() : "COMPOSITE";
        return new ResolvedAssignment(
                accounts,
                List.copyOf(candidates.values()),
                resolverType,
                objectMapper.writeValueAsString(resolutionPath), groups);
    }

    private void applySelfApprovalPolicy(FmTaskPolicy policy, String initiatorAccount,
            Set<String> accounts, Map<String, FmResolverCandidateView> candidates)
            throws ServiceException {
        if (!accounts.contains(initiatorAccount)) {
            return;
        }
        switch (policy.getSelfApprovalPolicy()) {
            case "ALLOW" -> { return; }
            case "INCIDENT" -> throw new ServiceException(
                    "自簽政策要求建立 Assignment Incident");
            case "SKIP_TO_NEXT", "REQUIRE_ALTERNATE" -> {
                accounts.remove(initiatorAccount);
                candidates.remove(initiatorAccount);
                if ("REQUIRE_ALTERNATE".equals(policy.getSelfApprovalPolicy())
                        && accounts.isEmpty()) {
                    throw new ServiceException(
                            "自簽政策要求替代簽核人，但 Resolver 沒有其他人員");
                }
            }
            default -> throw new ServiceException("不支援的自簽政策");
        }
    }

    private void applyDuplicatePolicy(FmTaskPolicy policy, String tenantId,
            String processInstanceId, Set<String> accounts,
            Map<String, FmResolverCandidateView> candidates) throws ServiceException {
        if ("KEEP_EACH_LEVEL".equals(policy.getDuplicatePolicy()) || StringUtils.isBlank(processInstanceId)) {
            return;
        }
        Map<String, Object> parameters = new java.util.HashMap<>();
        parameters.put("tenantId", tenantId);
        parameters.put("processInstanceId", processInstanceId);
        List<FmTaskAction> history = taskActionService.selectListByParams(
                parameters, "ACTION_DATE", "ASC").getValue();
        if (history == null || history.isEmpty()) {
            return;
        }
        // RESUBMIT is recorded before Flowable creates the next task. Earlier
        // approvals remain in the audit trail but cannot approve revised data.
        List<FmTaskAction> approved = new ArrayList<>();
        for (FmTaskAction action : history) {
            if ("RESUBMIT".equals(action.getActionType())) {
                approved.clear();
            } else if ("APPROVE".equals(action.getActionType())) {
                approved.add(action);
            }
        }
        if (approved.isEmpty()) {
            return;
        }
        Set<String> excluded = new LinkedHashSet<>();
        if ("SKIP_ALREADY_APPROVED".equals(policy.getDuplicatePolicy())) {
            approved.stream().filter(action -> "APPROVED".equals(action.getOutcome()))
                    .map(FmTaskAction::getActorAccount)
                    .filter(StringUtils::isNotBlank).forEach(excluded::add);
        } else if ("MERGE_CONSECUTIVE".equals(policy.getDuplicatePolicy())) {
            String last = approved.getLast().getActorAccount();
            if (StringUtils.isNotBlank(last)) {
                excluded.add(last);
            }
        } else {
            throw new ServiceException("不支援的重複簽核政策");
        }
        accounts.removeAll(excluded);
        excluded.forEach(candidates::remove);
    }


    // Resolve the original chain first. A sequential task can start long after preflight.
    private Map<String, String> assignAtCreation(DelegateTask task, RuntimeContext context,
            FmTaskPolicy policy, ResolvedAssignment resolved, Date now,
            Map<String, String> grants) throws ServiceException {
        Set<String> principals = switch (policy.getAssignmentMode()) {
            case "ASSIGNEE" -> Set.of(resolved.accounts().iterator().next());
            case "CANDIDATE" -> resolved.accounts();
            case "ALL", "SEQUENTIAL" -> {
                Object current = task.getVariable("flowmintAssignee");
                if (!(current instanceof String account) || !resolved.accounts().contains(account)) {
                    throw new ServiceException("Multi-instance 簽核人變數不正確");
                }
                yield Set.of(account);
            }
            default -> throw new ServiceException("不支援的 User Task 派送方式");
        };
        Map<String, String> replacements = new LinkedHashMap<>();
        Set<String> targets = new LinkedHashSet<>();
        for (String principal : principals) {
            var grant = leaveAssignment.find(context.tenantId(), context.processDefId(),
                    principal, resolved.groups().getOrDefault(principal, Set.of()), now);
            String target = principal;
            if (grant != null) {
                target = grant.getDelegateAccount();
                if (resolved.accounts().contains(target)) {
                    throw new ServiceException("請假代簽人與原簽核名單重複");
                }
                if ("ALL".equals(policy.getAssignmentMode())) {
                    leaveAssignment.checkParallelTarget(context.tenantId(), context.processDefId(),
                            principal, target, resolved.accounts(), resolved.groups(), now);
                }
                replacements.put(principal, target);
                grants.put(principal, grant.getDelegationId());
            }
            if (!targets.add(target)) {
                throw new ServiceException("多位簽核人指向同一請假代簽人");
            }
        }
        if (!replacements.isEmpty()) {
            // Never silently skip a required approval when a proxy is disqualified.
            Set<String> eligible = new LinkedHashSet<>(replacements.values());
            Map<String, FmResolverCandidateView> candidates = new LinkedHashMap<>();
            applySelfApprovalPolicy(policy, context.initiatorAccount(), eligible, candidates);
            applyDuplicatePolicy(policy, context.tenantId(), task.getProcessInstanceId(),
                    eligible, candidates);
            if (eligible.size() != replacements.size()) {
                throw new ServiceException("請假代簽人不符合自簽或重複簽核政策");
            }
        }
        if ("CANDIDATE".equals(policy.getAssignmentMode())) {
            task.addCandidateUsers(targets);
        } else {
            task.setAssignee(targets.iterator().next());
        }
        return replacements;
    }

    static List<String> assignmentNotificationRecipients(
            DelegateTask task, FmTaskPolicy policy, Set<String> accounts) {
        if ("CANDIDATE".equals(policy.getAssignmentMode())) {
            return List.copyOf(accounts);
        }
        return List.of(task.getAssignee());
    }

    private void applyDueDate(DelegateTask task, FmTaskPolicy policy) {
        if (policy.getDueHours() != null) {
            task.setDueDate(Date.from(java.time.Instant.now().plus(
                    policy.getDueHours(), java.time.temporal.ChronoUnit.HOURS)));
        }
    }

    private String stringVariable(DelegateTask task, String name) {
        Object value = task.getVariable(name);
        return value == null ? null : value.toString();
    }

    private String stringVariable(DelegateExecution execution, String name) {
        Object value = execution.getVariable(name);
        return value == null ? null : value.toString();
    }

    private Map<String, Object> stringKeyMap(Map<?, ?> source) {
        java.util.LinkedHashMap<String, Object> result = new java.util.LinkedHashMap<>();
        source.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }

    private record RuntimeContext(
            String tenantId,
            String processDefId,
            Integer versionNo,
            String initiatorAccount,
            String initiatorOrgUnitId,
            String formDataId,
            Map<String, Object> variables) {
    }

    private record ResolvedAssignment(
            Set<String> accounts,
            List<FmResolverCandidateView> candidates,
            String resolverType,
            String resolutionContext,
            Map<String, Set<String>> groups) {
    }
}

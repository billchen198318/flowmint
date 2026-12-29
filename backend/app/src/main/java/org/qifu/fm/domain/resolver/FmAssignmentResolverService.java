package org.qifu.fm.domain.resolver;

import java.util.Date;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.qifu.base.exception.ServiceException;
import org.qifu.fm.domain.authority.FmApprovalAuthorityConditionEvaluator;
import org.qifu.fm.dto.view.FmResolverCandidateView;
import org.qifu.fm.dto.view.FmResolverPreviewView;
import org.qifu.fm.entity.FmApprovalGroup;
import org.qifu.fm.entity.FmApprovalGroupMember;
import org.qifu.fm.entity.FmApprovalAuthority;
import org.qifu.fm.entity.FmApprovalAuthorityRule;
import org.qifu.fm.entity.FmEmployee;
import org.qifu.fm.entity.FmEmployeeOrgAssignment;
import org.qifu.fm.entity.FmEmployeeDuty;
import org.qifu.fm.entity.FmOrgDuty;
import org.qifu.fm.entity.FmOrgUnitHead;
import org.qifu.fm.entity.FmOrgUnitVersion;
import org.qifu.fm.entity.FmOrgApprovalLevel;
import org.qifu.fm.entity.FmOrgTitle;
import org.qifu.fm.entity.FmTaskAssignmentRule;
import org.qifu.fm.entity.FmTaskPolicy;
import org.qifu.fm.entity.FmTenantAccount;
import org.qifu.fm.service.IFmApprovalGroupMemberService;
import org.qifu.fm.service.IFmApprovalGroupService;
import org.qifu.fm.service.IFmApprovalAuthorityRuleService;
import org.qifu.fm.service.IFmApprovalAuthorityService;
import org.qifu.fm.service.IFmEmployeeOrgAssignmentService;
import org.qifu.fm.service.IFmEmployeeService;
import org.qifu.fm.service.IFmEmployeeDutyService;
import org.qifu.fm.service.IFmOrgDutyService;
import org.qifu.fm.service.IFmOrgUnitHeadService;
import org.qifu.fm.service.IFmOrgUnitVersionService;
import org.qifu.fm.service.IFmOrgApprovalLevelService;
import org.qifu.fm.service.IFmOrgTitleService;
import org.qifu.fm.service.IFmTenantAccountService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
@Transactional(readOnly = true)
public class FmAssignmentResolverService implements IFmAssignmentResolverService {

    private final IFmEmployeeService employeeService;
    private final IFmEmployeeOrgAssignmentService assignmentService;
    private final IFmOrgUnitHeadService orgUnitHeadService;
    private final IFmOrgUnitVersionService orgUnitVersionService;
    private final IFmApprovalGroupService approvalGroupService;
    private final IFmApprovalGroupMemberService approvalGroupMemberService;
    private final ObjectMapper objectMapper;
    private final IFmOrgTitleService orgTitleService;
    private final IFmOrgApprovalLevelService orgApprovalLevelService;
    private final IFmEmployeeDutyService employeeDutyService;
    private final IFmOrgDutyService orgDutyService;
    private final IFmApprovalAuthorityService approvalAuthorityService;
    private final IFmApprovalAuthorityRuleService approvalAuthorityRuleService;
    private final FmApprovalAuthorityConditionEvaluator conditionEvaluator;
    private final IFmTenantAccountService tenantAccountService;

    public FmAssignmentResolverService(
            IFmEmployeeService employeeService,
            IFmEmployeeOrgAssignmentService assignmentService,
            IFmOrgUnitHeadService orgUnitHeadService,
            IFmOrgUnitVersionService orgUnitVersionService,
            IFmApprovalGroupService approvalGroupService,
            IFmApprovalGroupMemberService approvalGroupMemberService,
            IFmOrgTitleService orgTitleService,
            IFmOrgApprovalLevelService orgApprovalLevelService,
            IFmEmployeeDutyService employeeDutyService,
            IFmOrgDutyService orgDutyService,
            IFmApprovalAuthorityService approvalAuthorityService,
            IFmApprovalAuthorityRuleService approvalAuthorityRuleService,
            FmApprovalAuthorityConditionEvaluator conditionEvaluator,
            IFmTenantAccountService tenantAccountService,
            ObjectMapper objectMapper) {
        this.employeeService = employeeService;
        this.assignmentService = assignmentService;
        this.orgUnitHeadService = orgUnitHeadService;
        this.orgUnitVersionService = orgUnitVersionService;
        this.approvalGroupService = approvalGroupService;
        this.approvalGroupMemberService = approvalGroupMemberService;
        this.orgTitleService = orgTitleService;
        this.orgApprovalLevelService = orgApprovalLevelService;
        this.employeeDutyService = employeeDutyService;
        this.orgDutyService = orgDutyService;
        this.approvalAuthorityService = approvalAuthorityService;
        this.approvalAuthorityRuleService = approvalAuthorityRuleService;
        this.conditionEvaluator = conditionEvaluator;
        this.tenantAccountService = tenantAccountService;
        this.objectMapper = objectMapper;
    }

    @Override
    public FmResolverPreviewView resolve(
            FmTaskAssignmentRule rule,
            String initiatorAccount) throws ServiceException {
        return resolve(rule, initiatorAccount, Map.of());
    }

    @Override
    public FmResolverPreviewView resolve(
            FmTaskAssignmentRule rule,
            String initiatorAccount,
            Map<String, Object> variables) throws ServiceException {
        return resolve(rule, initiatorAccount, variables, null);
    }

    @Override
    public FmResolverPreviewView resolve(
            FmTaskAssignmentRule rule, String initiatorAccount,
            Map<String, Object> variables, FmTaskPolicy policy) throws ServiceException {
        if (StringUtils.isBlank(initiatorAccount)) {
            return result(rule, "ERROR", "請選擇測試申請人", List.of());
        }
        FmEmployee initiator = activeEmployeeByAccount(rule.getTenantId(), initiatorAccount);
        if (initiator == null) {
            return result(rule, "NOT_FOUND", "找不到啟用中的申請人", List.of());
        }
        FmEmployeeOrgAssignment assignment = requiresPrimaryAssignment(rule.getResolverType())
                ? primaryAssignment(rule.getTenantId(), initiator.getEmployeeId()) : null;
        if (requiresPrimaryAssignment(rule.getResolverType()) && assignment == null) {
            return result(rule, "NOT_FOUND", "申請人沒有啟用中的主要部門配置", List.of());
        }
        Map<String, Object> safeVariables = variables == null ? Map.of() : variables;
        boolean skipOwnHead = IFmAssignmentResolverService.shouldSkipOwnHead(rule, policy);
        FmResolverPreviewView resolved = skipOwnHead
                ? nonSelfOrgHead(rule, assignment.getOrgUnitId(), initiatorAccount)
                : resolveType(rule, assignment, safeVariables);
        if ("RESOLVED".equals(resolved.resultStatus())) {
            return resolved;
        }
        FmResolverPreviewView fallback = resolveFallback(rule, initiator, resolved, safeVariables);
        if (!skipOwnHead || !"RESOLVED".equals(fallback.resultStatus())) {
            return fallback;
        }
        var alternatives = fallback.candidates().stream()
                .filter(candidate -> !initiatorAccount.equals(candidate.account())).toList();
        return alternatives.isEmpty()
                ? result(rule, "NOT_FOUND", "備援規則未提供申請人以外的簽核人", List.of())
                : result(rule, "RESOLVED", fallback.message(), alternatives);
    }

    private FmResolverPreviewView resolveType(FmTaskAssignmentRule rule,
            FmEmployeeOrgAssignment assignment, Map<String, Object> variables)
            throws ServiceException {
        return switch (rule.getResolverType()) {
            case "FIXED_ACCOUNT" -> fixedAccounts(rule);
            case "APPROVAL_GROUP" -> approvalGroup(rule);
            case "DIRECT_MANAGER" -> directManager(rule, assignment);
            case "INITIATOR_ORG_HEAD" -> orgUnitHead(rule, assignment.getOrgUnitId());
            case "PARENT_ORG_HEAD" -> parentOrgUnitHead(rule, assignment.getOrgUnitId());
            case "NEXT_HIGHER_LEVEL_HEAD" -> nextHigherLevelHead(rule, assignment);
            case "TARGET_LEVEL_HEAD" -> targetLevelHead(rule, assignment);
            case "ROOT_ORG_HEAD" -> rootOrgUnitHead(rule, assignment.getOrgUnitId());
            case "MANAGER_CHAIN" -> managerChain(rule, assignment);
            case "LEVEL_HEAD_CHAIN" -> levelHeadChain(rule, assignment.getOrgUnitId());
            case "ORG_TITLE" -> orgTitle(rule, assignment.getOrgUnitId());
            case "ORG_DUTY" -> orgDuty(rule, assignment.getOrgUnitId());
            case "APPROVAL_AUTHORITY" -> approvalAuthority(
                    rule,
                    assignment,
                    variables);
            case "FORM_ACCOUNT_FIELD" -> formAccountField(
                    rule, variables);
            case "FORM_ACCOUNT_FIELD_MANAGER" -> formAccountFieldManager(
                    rule, variables);
            default -> result(rule, "UNSUPPORTED",
                    "此 Resolver 類型尚未納入第一階段預覽", List.of());
        };
    }

    private FmResolverPreviewView approvalAuthority(
            FmTaskAssignmentRule taskRule,
            FmEmployeeOrgAssignment assignment,
            Map<String, Object> variables) throws ServiceException {
        String authorityId = config(taskRule).path("approvalAuthorityId").asString();
        if (StringUtils.isBlank(authorityId)) {
            return result(taskRule, "ERROR", "尚未選擇核決權限", List.of());
        }
        Map<String, Object> parameters = activeParameters(taskRule.getTenantId());
        parameters.put("approvalAuthorityId", authorityId);
        FmApprovalAuthority authority = approvalAuthorityService
                .selectListByParams(parameters).getValue().stream()
                .filter(value -> isEffective(value.getEffectiveFrom(), value.getEffectiveTo()))
                .findFirst().orElse(null);
        if (authority == null) {
            return result(taskRule, "NOT_FOUND", "核決權限不存在、未啟用或尚未生效", List.of());
        }
        List<FmApprovalAuthorityRule> authorityRules = approvalAuthorityRuleService
                .findByAuthority(taskRule.getTenantId(), authorityId).stream()
                .filter(value -> "ACTIVE".equals(value.getStatus()))
                .toList();
        Map<String, FmResolverCandidateView> candidates = new LinkedHashMap<>();
        int matchedRules = 0;
        boolean complete = true;
        for (FmApprovalAuthorityRule authorityRule : authorityRules) {
            if (!conditionEvaluator.matches(authorityRule.getConditionConfig(), variables)) {
                continue;
            }
            matchedRules++;
            FmResolverPreviewView target = resolveAuthorityTarget(
                    taskRule,
                    assignment,
                    authorityRule);
            if (!"RESOLVED".equals(target.resultStatus()) || target.candidates().isEmpty()) {
                return result(taskRule, "RESOLVED".equals(target.resultStatus()) ? "NOT_FOUND" : target.resultStatus(),
                        "核決權限「" + authority.getAuthorityName() + "」規則序號 " + authorityRule.getRuleSeq()
                                + "（" + authorityRule.getTargetType() + "）無法指派：" + target.message(),
                        List.of());
            }
            for (FmResolverCandidateView candidate : target.candidates()) {
                if (StringUtils.isBlank(candidate.account())) {
                    return result(taskRule, "NOT_FOUND", "核決規則序號 " + authorityRule.getRuleSeq()
                            + " 的簽核人缺少帳號", List.of());
                }
                if (candidates.size() >= taskRule.getMaxResults()) {
                    complete = false;
                    break;
                }
                candidates.putIfAbsent(candidate.employeeId(), candidate);
            }
            if ("Y".equals(authorityRule.getStopAfterApproval())) {
                break;
            }
        }
        if (matchedRules == 0) {
            return result(taskRule, "NOT_FOUND", "表單資料未符合任何核決條件", List.of());
        }
        if (candidates.isEmpty()) {
            return result(taskRule, "NOT_FOUND", "核決條件已命中，但找不到有效簽核人", List.of());
        }
        return new FmResolverPreviewView(taskRule.getTaskDefKey(), taskRule.getRuleSeq(),
                taskRule.getResolverType(), "RESOLVED",
                "已依核決權限「" + authority.getAuthorityName() + "」解析簽核人",
                List.copyOf(candidates.values()), complete);
    }

    private FmResolverPreviewView resolveAuthorityTarget(
            FmTaskAssignmentRule taskRule,
            FmEmployeeOrgAssignment assignment,
            FmApprovalAuthorityRule authorityRule) throws ServiceException {
        FmTaskAssignmentRule targetRule = authorityTargetRule(taskRule, authorityRule);
        return switch (authorityRule.getTargetType()) {
            case "APPROVAL_LEVEL" -> targetLevelHead(targetRule, assignment);
            case "ORG_TITLE" -> orgTitle(targetRule, assignment.getOrgUnitId());
            case "ORG_DUTY" -> orgDuty(targetRule, assignment.getOrgUnitId());
            case "APPROVAL_GROUP" -> approvalGroup(targetRule);
            case "FIXED_ACCOUNT" -> fixedAccounts(targetRule);
            default -> result(taskRule, "ERROR", "不支援的核決簽核目標", List.of());
        };
    }

    private FmTaskAssignmentRule authorityTargetRule(
            FmTaskAssignmentRule taskRule,
            FmApprovalAuthorityRule authorityRule) throws ServiceException {
        FmTaskAssignmentRule targetRule = new FmTaskAssignmentRule();
        targetRule.setTenantId(taskRule.getTenantId());
        targetRule.setTaskDefKey(taskRule.getTaskDefKey());
        targetRule.setRuleSeq(taskRule.getRuleSeq());
        targetRule.setResolverType(authorityRule.getTargetType());
        targetRule.setMaxResults(taskRule.getMaxResults());
        Map<String, Object> config = switch (authorityRule.getTargetType()) {
            case "APPROVAL_LEVEL" -> Map.of(
                    "approvalLevelId", authorityRule.getTargetRefId(),
                    "levelMatchMode", authorityLevelMatchMode(authorityRule));
            case "ORG_TITLE" -> Map.of("titleId", authorityRule.getTargetRefId());
            case "ORG_DUTY" -> Map.of("dutyId", authorityRule.getTargetRefId());
            case "APPROVAL_GROUP" -> Map.of(
                    "approvalGroupId", authorityRule.getTargetRefId());
            case "FIXED_ACCOUNT" -> Map.of(
                    "accounts", List.of(authorityRule.getTargetRefId()));
            default -> Map.of();
        };
        targetRule.setResolverConfig(objectMapper.writeValueAsString(config));
        return targetRule;
    }

    private String authorityLevelMatchMode(FmApprovalAuthorityRule authorityRule)
            throws ServiceException {
        if (StringUtils.isBlank(authorityRule.getResolverConfig())) {
            return "EXACT";
        }
        try {
            JsonNode config = objectMapper.readTree(authorityRule.getResolverConfig());
            return levelMatchMode(config);
        } catch (ServiceException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ServiceException("核決權限 Resolver Config JSON 格式錯誤");
        }
    }

    private FmResolverPreviewView orgTitle(
            FmTaskAssignmentRule rule,
            String orgUnitId) throws ServiceException {
        String titleId = config(rule).path("titleId").asString();
        if (StringUtils.isBlank(titleId)) {
            return result(rule, "ERROR", "尚未選擇組織職稱", List.of());
        }
        Map<String, Object> titleParameters = activeParameters(rule.getTenantId());
        titleParameters.put("titleId", titleId);
        FmOrgTitle title = orgTitleService.selectListByParams(titleParameters)
                .getValue().stream()
                .filter(value -> isEffective(value.getEffectiveFrom(), value.getEffectiveTo()))
                .findFirst().orElse(null);
        if (title == null) {
            return result(rule, "NOT_FOUND", "組織職稱不存在、未啟用或尚未生效", List.of());
        }
        Map<String, Object> parameters = activeParameters(rule.getTenantId());
        parameters.put("orgUnitId", orgUnitId);
        parameters.put("titleId", titleId);
        List<FmEmployeeOrgAssignment> assignments = assignmentService
                .selectListByParams(parameters, "EMPLOYEE_ORG_ASSIGNMENT_ID", "ASC").getValue();
        Map<String, FmResolverCandidateView> candidates = new LinkedHashMap<>();
        for (FmEmployeeOrgAssignment assignment : assignments) {
            if (candidates.size() >= rule.getMaxResults()) {
                break;
            }
            if (isEffective(assignment.getEffectiveFrom(), assignment.getEffectiveTo())) {
                addEmployeeCandidate(rule.getTenantId(), assignment.getEmployeeId(), candidates);
            }
        }
        if (candidates.isEmpty()) {
            return result(rule, "NOT_FOUND", "申請人所屬單位沒有此職稱的有效任職者", List.of());
        }
        return result(rule, "RESOLVED", "已解析申請人所屬單位的指定職稱",
                List.copyOf(candidates.values()));
    }

    private FmResolverPreviewView orgDuty(
            FmTaskAssignmentRule rule,
            String orgUnitId) throws ServiceException {
        String dutyId = config(rule).path("dutyId").asString();
        if (StringUtils.isBlank(dutyId)) {
            return result(rule, "ERROR", "尚未選擇組織職務", List.of());
        }
        Map<String, Object> dutyParameters = activeParameters(rule.getTenantId());
        dutyParameters.put("dutyId", dutyId);
        dutyParameters.put("orgUnitId", orgUnitId);
        FmOrgDuty duty = orgDutyService.selectListByParams(dutyParameters).getValue().stream()
                .filter(value -> isEffective(value.getEffectiveFrom(), value.getEffectiveTo()))
                .findFirst().orElse(null);
        if (duty == null) {
            return result(rule, "NOT_FOUND", "此職務不屬於申請人所屬單位或未啟用", List.of());
        }
        Map<String, Object> memberParameters = activeParameters(rule.getTenantId());
        memberParameters.put("dutyId", dutyId);
        List<FmEmployeeDuty> members = employeeDutyService
                .selectListByParams(memberParameters, "IS_PRIMARY DESC,EFFECTIVE_FROM,EMPLOYEE_DUTY_ID", "ASC")
                .getValue();
        Map<String, FmResolverCandidateView> candidates = new LinkedHashMap<>();
        for (FmEmployeeDuty member : members) {
            if (candidates.size() >= rule.getMaxResults()) {
                break;
            }
            if (!isEffective(member.getEffectiveFrom(), member.getEffectiveTo())) {
                continue;
            }
            FmEmployeeOrgAssignment assignment = assignmentByBusinessId(
                    rule.getTenantId(), member.getEmployeeOrgAssignmentId());
            if (assignment != null && orgUnitId.equals(assignment.getOrgUnitId())) {
                addEmployeeCandidate(rule.getTenantId(), assignment.getEmployeeId(), candidates);
            }
        }
        if (candidates.isEmpty()) {
            return result(rule, "NOT_FOUND", "此職務沒有啟用中的有效擔任者", List.of());
        }
        return result(rule, "RESOLVED", "已解析組織職務「" + duty.getDutyName() + "」",
                List.copyOf(candidates.values()));
    }

    private FmResolverPreviewView nextHigherLevelHead(
            FmTaskAssignmentRule rule,
            FmEmployeeOrgAssignment assignment) throws ServiceException {
        FmOrgApprovalLevel currentLevel = approvalLevel(rule.getTenantId(), assignment);
        if (currentLevel == null) {
            return result(rule, "NOT_FOUND", "申請人的職稱未配置簽核層級", List.of());
        }
        FmEmployeeOrgAssignment manager = assignment;
        Set<String> visited = new HashSet<>();
        visited.add(assignment.getEmployeeId());
        while (true) {
            manager = managerAssignment(rule.getTenantId(), manager);
            if (manager == null) {
                break;
            }
            if (!visited.add(manager.getEmployeeId())) {
                return managerCycle(rule);
            }
            FmOrgApprovalLevel managerLevel = approvalLevel(rule.getTenantId(), manager);
            if (managerLevel != null
                    && managerLevel.getLevelOrder() < currentLevel.getLevelOrder()
                    && activeEmployeeById(rule.getTenantId(), manager.getEmployeeId()) != null) {
                return employeeResult(rule, manager.getEmployeeId(),
                        "已解析下一個較高簽核層級主管「" + managerLevel.getLevelName() + "」");
            }
        }
        return result(rule, "NOT_FOUND", "主管鏈中沒有更高簽核層級", List.of());
    }

    private FmResolverPreviewView targetLevelHead(
            FmTaskAssignmentRule rule,
            FmEmployeeOrgAssignment assignment) throws ServiceException {
        JsonNode resolverConfig = config(rule);
        String targetLevelId = resolverConfig.path("approvalLevelId").asString();
        if (StringUtils.isBlank(targetLevelId)) {
            return result(rule, "ERROR", "尚未選擇目標簽核層級", List.of());
        }
        FmOrgApprovalLevel targetLevel = approvalLevelById(rule.getTenantId(), targetLevelId);
        if (targetLevel == null) {
            return result(rule, "NOT_FOUND", "目標簽核層級不存在或未啟用", List.of());
        }
        String matchMode = levelMatchMode(resolverConfig);
        if ("UP_TO_LEVEL".equals(matchMode)) {
            return upToLevelHead(rule, assignment, targetLevel);
        }
        FmEmployeeOrgAssignment manager = assignment;
        Set<String> visited = new HashSet<>();
        while (manager != null) {
            if (!visited.add(manager.getEmployeeId())) {
                return managerCycle(rule);
            }
            FmOrgApprovalLevel managerLevel = approvalLevel(rule.getTenantId(), manager);
            if (managerLevel != null
                    && levelMatches(matchMode, targetLevel, managerLevel)
                    && activeEmployeeById(rule.getTenantId(), manager.getEmployeeId()) != null) {
                return employeeResult(rule, manager.getEmployeeId(),
                        "已依 " + matchMode + " 解析目標簽核層級「"
                                + targetLevel.getLevelName() + "」");
            }
            manager = managerAssignment(rule.getTenantId(), manager);
        }
        return result(rule, "NOT_FOUND", "主管鏈中找不到符合 " + matchMode
                + " 的指定或更高簽核層級", List.of());
    }

    private FmResolverPreviewView upToLevelHead(
            FmTaskAssignmentRule rule,
            FmEmployeeOrgAssignment assignment,
            FmOrgApprovalLevel targetLevel) throws ServiceException {
        Map<String, FmResolverCandidateView> candidates = new LinkedHashMap<>();
        Set<String> visited = new HashSet<>();
        visited.add(assignment.getEmployeeId());
        FmEmployeeOrgAssignment manager = managerAssignment(rule.getTenantId(), assignment);
        while (manager != null) {
            if (!visited.add(manager.getEmployeeId())) {
                return managerCycle(rule);
            }
            FmOrgApprovalLevel managerLevel = approvalLevel(rule.getTenantId(), manager);
            if (managerLevel != null) {
                int candidateCountBefore = candidates.size();
                addEmployeeCandidate(rule.getTenantId(), manager.getEmployeeId(), candidates);
                if (managerLevel.getLevelOrder() <= targetLevel.getLevelOrder()
                        && candidates.size() > candidateCountBefore) {
                    return result(rule, "RESOLVED",
                            "已逐級解析至「" + managerLevel.getLevelName() + "」",
                            List.copyOf(candidates.values()));
                }
                if (candidates.size() >= rule.getMaxResults()) {
                    return result(rule, "NOT_FOUND",
                            "逐級簽核人數超過 MAX_RESULTS，尚未到達目標層級", List.of());
                }
            }
            manager = managerAssignment(rule.getTenantId(), manager);
        }
        return result(rule, "NOT_FOUND", "主管鏈未到達指定或更高簽核層級", List.of());
    }

    private boolean levelMatches(
            String matchMode,
            FmOrgApprovalLevel targetLevel,
            FmOrgApprovalLevel managerLevel) {
        return switch (matchMode) {
            case "EXACT" -> targetLevel.getApprovalLevelId()
                    .equals(managerLevel.getApprovalLevelId());
            case "EXACT_OR_HIGHER" -> managerLevel.getLevelOrder()
                    <= targetLevel.getLevelOrder();
            default -> false;
        };
    }

    private FmResolverPreviewView resolveFallback(FmTaskAssignmentRule sourceRule,
            FmEmployee initiator, FmResolverPreviewView primaryResult,
            Map<String, Object> variables) throws ServiceException {
        if (StringUtils.isBlank(sourceRule.getFallbackConfig())) {
            return primaryResult;
        }
        JsonNode fallback;
        try {
            fallback = objectMapper.readTree(sourceRule.getFallbackConfig());
        } catch (RuntimeException exception) {
            throw new ServiceException("Fallback Config JSON 格式錯誤");
        }
        if (fallback.isObject() && fallback.isEmpty()) {
            return primaryResult;
        }
        String fallbackType = fallback.path("resolverType").asString();
        JsonNode fallbackResolverConfig = fallback.path("resolverConfig");
        if (StringUtils.isBlank(fallbackType) || !fallbackResolverConfig.isObject()) {
            throw new ServiceException("Fallback Config 必須包含 resolverType 與 resolverConfig");
        }
        FmTaskAssignmentRule fallbackRule = new FmTaskAssignmentRule();
        fallbackRule.setTenantId(sourceRule.getTenantId());
        fallbackRule.setTaskDefKey(sourceRule.getTaskDefKey());
        fallbackRule.setRuleSeq(sourceRule.getRuleSeq());
        fallbackRule.setResolverType(fallbackType);
        fallbackRule.setResolverConfig(objectMapper.writeValueAsString(fallbackResolverConfig));
        fallbackRule.setMaxResults(sourceRule.getMaxResults());
        FmEmployeeOrgAssignment assignment = requiresPrimaryAssignment(fallbackType)
                ? primaryAssignment(sourceRule.getTenantId(), initiator.getEmployeeId()) : null;
        if (requiresPrimaryAssignment(fallbackType) && assignment == null) {
            return result(sourceRule, "NOT_FOUND",
                    "主 Resolver 與 Fallback 均無法解析有效簽核人", List.of());
        }
        FmResolverPreviewView fallbackResult = resolveType(
                fallbackRule, assignment, variables);
        return new FmResolverPreviewView(sourceRule.getTaskDefKey(),
                sourceRule.getRuleSeq(), sourceRule.getResolverType(),
                fallbackResult.resultStatus(),
                "Fallback " + fallbackType + ": " + fallbackResult.message(),
                fallbackResult.candidates());
    }

    private boolean requiresPrimaryAssignment(String resolverType) {
        return !Set.of("FIXED_ACCOUNT", "APPROVAL_GROUP", "FORM_ACCOUNT_FIELD",
                "FORM_ACCOUNT_FIELD_MANAGER")
                .contains(resolverType);
    }

    private FmResolverPreviewView formAccountField(
            FmTaskAssignmentRule rule,
            Map<String, Object> variables) throws ServiceException {
        String fieldKey = config(rule).path("fieldKey").asString();
        if (StringUtils.isBlank(fieldKey)) {
            return result(rule, "ERROR", "尚未選擇表單帳號欄位", List.of());
        }
        Object formValue = variables.get("form");
        Object fieldValue = readFormField(formValue, fieldKey);
        List<?> accounts = fieldValue instanceof List<?> values
                ? values : fieldValue == null ? List.of() : List.of(fieldValue);
        Map<String, FmResolverCandidateView> candidates = new LinkedHashMap<>();
        for (Object value : accounts) {
            if (candidates.size() >= rule.getMaxResults()) {
                break;
            }
            Object accountValue = value instanceof Map<?, ?> option
                    && option.containsKey("value") ? option.get("value") : value;
            String account = accountValue == null
                    ? null : accountValue.toString().trim();
            if (StringUtils.isBlank(account)) {
                continue;
            }
            FmEmployee employee = activeEmployeeByAccount(rule.getTenantId(), account);
            if (employee == null) {
                return result(rule, "NOT_FOUND",
                        "表單欄位包含不存在或未啟用的帳號：" + account, List.of());
            }
            candidates.putIfAbsent(employee.getEmployeeId(), candidate(employee));
        }
        if (candidates.isEmpty()) {
            return result(rule, "NOT_FOUND", "表單帳號欄位沒有選擇有效人員", List.of());
        }
        return result(rule, "RESOLVED", "已由表單欄位「" + fieldKey + "」解析簽核人",
                List.copyOf(candidates.values()));
    }

    private FmResolverPreviewView formAccountFieldManager(
            FmTaskAssignmentRule rule,
            Map<String, Object> variables) throws ServiceException {
        String fieldKey = config(rule).path("fieldKey").asString();
        if (StringUtils.isBlank(fieldKey)) {
            return result(rule, "ERROR", "尚未選擇表單帳號欄位", List.of());
        }
        Object fieldValue = readFormField(variables.get("form"), fieldKey);
        List<?> accounts = fieldValue instanceof List<?> values
                ? values : fieldValue == null ? List.of() : List.of(fieldValue);
        Map<String, FmResolverCandidateView> candidates = new LinkedHashMap<>();
        for (Object value : accounts) {
            if (candidates.size() >= rule.getMaxResults()) {
                break;
            }
            Object accountValue = value instanceof Map<?, ?> option
                    && option.containsKey("value") ? option.get("value") : value;
            String account = accountValue == null ? null : accountValue.toString().trim();
            if (StringUtils.isBlank(account)) {
                continue;
            }
            FmEmployee employee = activeEmployeeByAccount(rule.getTenantId(), account);
            if (employee == null) {
                return result(rule, "NOT_FOUND",
                        "表單欄位包含不存在或未啟用的帳號：" + account, List.of());
            }
            FmEmployeeOrgAssignment employeeAssignment = primaryAssignment(
                    rule.getTenantId(), employee.getEmployeeId());
            if (employeeAssignment == null) {
                return result(rule, "NOT_FOUND", "表單指定人員沒有有效主要任職", List.of());
            }
            FmResolverPreviewView manager = directManager(rule, employeeAssignment);
            if (!"RESOLVED".equals(manager.resultStatus())) {
                return manager;
            }
            for (FmResolverCandidateView candidate : manager.candidates()) {
                candidates.putIfAbsent(candidate.employeeId(), candidate);
            }
        }
        return candidates.isEmpty()
                ? result(rule, "NOT_FOUND", "表單帳號欄位沒有選擇有效人員", List.of())
                : result(rule, "RESOLVED", "已由表單欄位「" + fieldKey
                        + "」解析人員的直屬主管", List.copyOf(candidates.values()));
    }

    private Object readFormField(Object source, String fieldKey) {
        if (!(source instanceof Map<?, ?> form)) {
            return null;
        }
        if (fieldKey.contains(".")) {
            Object current = form;
            for (String segment : fieldKey.split("\\.")) {
                if (!(current instanceof Map<?, ?> currentMap)) {
                    return null;
                }
                current = currentMap.get(segment);
            }
            return current;
        }
        if (form.containsKey(fieldKey)) {
            return form.get(fieldKey);
        }
        for (Object nested : form.values()) {
            Object found = readFormField(nested, fieldKey);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private String levelMatchMode(JsonNode config) throws ServiceException {
        String mode = config.path("levelMatchMode").asString("EXACT");
        if (!Set.of("EXACT", "EXACT_OR_HIGHER", "UP_TO_LEVEL").contains(mode)) {
            throw new ServiceException("不支援的簽核層級匹配模式");
        }
        return mode;
    }

    private FmOrgApprovalLevel approvalLevel(
            String tenantId,
            FmEmployeeOrgAssignment assignment) throws ServiceException {
        if (StringUtils.isBlank(assignment.getTitleId())) {
            return null;
        }
        Map<String, Object> titleParameters = activeParameters(tenantId);
        titleParameters.put("titleId", assignment.getTitleId());
        FmOrgTitle title = orgTitleService.selectListByParams(titleParameters).getValue().stream()
                .filter(value -> isEffective(value.getEffectiveFrom(), value.getEffectiveTo()))
                .findFirst().orElse(null);
        return title == null ? null : approvalLevelById(tenantId, title.getApprovalLevelId());
    }

    private FmOrgApprovalLevel approvalLevelById(String tenantId, String approvalLevelId)
            throws ServiceException {
        Map<String, Object> parameters = activeParameters(tenantId);
        parameters.put("approvalLevelId", approvalLevelId);
        return orgApprovalLevelService.selectListByParams(parameters).getValue().stream()
                .filter(value -> isEffective(value.getEffectiveFrom(), value.getEffectiveTo()))
                .findFirst().orElse(null);
    }

    private FmResolverPreviewView fixedAccounts(FmTaskAssignmentRule rule)
            throws ServiceException {
        JsonNode accounts = config(rule).path("accounts");
        if (!accounts.isArray() || accounts.size() == 0) {
            return result(rule, "ERROR", "指定帳號規則尚未選擇帳號", List.of());
        }
        Map<String, FmResolverCandidateView> candidates = new LinkedHashMap<>();
        for (JsonNode accountNode : accounts) {
            if (candidates.size() >= rule.getMaxResults()) {
                break;
            }
            FmEmployee employee = activeEmployeeByAccount(
                    rule.getTenantId(), accountNode.asString());
            if (employee != null) {
                candidates.putIfAbsent(employee.getEmployeeId(), candidate(employee));
            }
        }
        if (candidates.isEmpty()) {
            return result(rule, "NOT_FOUND", "指定帳號均不存在或未啟用", List.of());
        }
        return result(rule, "RESOLVED", "已解析指定帳號",
                List.copyOf(candidates.values()));
    }

    private FmResolverPreviewView approvalGroup(FmTaskAssignmentRule rule)
            throws ServiceException {
        String approvalGroupId = config(rule).path("approvalGroupId").asString();
        if (StringUtils.isBlank(approvalGroupId)) {
            return result(rule, "ERROR", "簽核群組規則尚未選擇群組", List.of());
        }
        Map<String, Object> groupParameters = activeParameters(rule.getTenantId());
        groupParameters.put("approvalGroupId", approvalGroupId);
        FmApprovalGroup group = approvalGroupService.selectListByParams(groupParameters)
                .getValue().stream().findFirst().orElse(null);
        if (group == null) {
            return result(rule, "NOT_FOUND", "簽核群組不存在或未啟用", List.of());
        }
        Map<String, Object> memberParameters = activeParameters(rule.getTenantId());
        memberParameters.put("approvalGroupId", approvalGroupId);
        List<FmApprovalGroupMember> members = approvalGroupMemberService
                .selectListByParams(memberParameters, "PRIORITY", "ASC").getValue();
        members = members.stream().sorted(Comparator
                .comparing(FmApprovalGroupMember::getPriority,
                        Comparator.nullsLast(Integer::compareTo))
                .thenComparing(FmApprovalGroupMember::getEmployeeId,
                        Comparator.nullsLast(String::compareTo))
                .thenComparing(FmApprovalGroupMember::getApprovalGroupMemberId,
                        Comparator.nullsLast(String::compareTo)))
                .toList();
        Map<String, FmResolverCandidateView> candidates = new LinkedHashMap<>();
        for (FmApprovalGroupMember member : members) {
            if (candidates.size() >= rule.getMaxResults()) {
                break;
            }
            if (isEffective(member.getEffectiveFrom(), member.getEffectiveTo())) {
                addEmployeeCandidate(rule.getTenantId(), member.getEmployeeId(), candidates);
            }
        }
        if (candidates.isEmpty()) {
            return result(rule, "NOT_FOUND", "簽核群組沒有啟用中的有效成員", List.of());
        }
        return result(rule, "RESOLVED", "已解析簽核群組「" + group.getGroupName() + "」",
                List.copyOf(candidates.values()));
    }

    private JsonNode config(FmTaskAssignmentRule rule) throws ServiceException {
        try {
            return objectMapper.readTree(StringUtils.defaultIfBlank(
                    rule.getResolverConfig(), "{}"));
        } catch (RuntimeException exception) {
            throw new ServiceException("Resolver 參數不是有效的 JSON");
        }
    }

    private FmResolverPreviewView nonSelfOrgHead(FmTaskAssignmentRule rule,
            String unitId, String initiatorAccount) throws ServiceException {
        Set<String> visited = new HashSet<>();
        while (StringUtils.isNotBlank(unitId)) {
            if (!visited.add(unitId)) {
                return result(rule, "ERROR", "組織階層存在循環，無法解析上級主管", List.of());
            }
            FmResolverPreviewView head = orgUnitHead(rule, unitId);
            if (!"RESOLVED".equals(head.resultStatus())) {
                // A vacant home unit retains its configured fallback.
                if (visited.size() == 1) return head;
            } else if (!initiatorAccount.equals(head.candidates().getFirst().account())) {
                return visited.size() == 1 ? head
                        : result(rule, "RESOLVED", "已略過申請人本人，解析上級單位主管", head.candidates());
            }
            FmOrgUnitVersion unit = currentOrgUnit(rule.getTenantId(), unitId);
            unitId = unit == null ? null : unit.getParentOrgUnitId();
        }
        return result(rule, "NOT_FOUND", "略過申請人本人後找不到有效上級主管", List.of());
    }

    private FmResolverPreviewView parentOrgUnitHead(
            FmTaskAssignmentRule rule,
            String orgUnitId) throws ServiceException {
        FmOrgUnitVersion unit = currentOrgUnit(rule.getTenantId(), orgUnitId);
        if (unit == null || StringUtils.isBlank(unit.getParentOrgUnitId())) {
            return result(rule, "NOT_FOUND", "申請人所屬單位沒有上一層單位", List.of());
        }
        return orgUnitHead(rule, unit.getParentOrgUnitId());
    }

    private FmResolverPreviewView rootOrgUnitHead(
            FmTaskAssignmentRule rule,
            String orgUnitId) throws ServiceException {
        String currentId = orgUnitId;
        Set<String> visited = new HashSet<>();
        while (visited.add(currentId)) {
            FmOrgUnitVersion unit = currentOrgUnit(rule.getTenantId(), currentId);
            if (unit == null || StringUtils.isBlank(unit.getParentOrgUnitId())) {
                return orgUnitHead(rule, currentId);
            }
            currentId = unit.getParentOrgUnitId();
        }
        return result(rule, "ERROR", "組織階層存在循環，無法解析最高層主管", List.of());
    }

    private FmResolverPreviewView managerCycle(FmTaskAssignmentRule rule) {
        return result(rule, "ERROR", "直屬主管鏈出現重複員工，請檢查主管配置", List.of());
    }

    private FmResolverPreviewView managerChain(
            FmTaskAssignmentRule rule,
            FmEmployeeOrgAssignment assignment) throws ServiceException {
        Map<String, FmResolverCandidateView> candidates = new LinkedHashMap<>();
        Set<String> visited = new HashSet<>();
        FmEmployeeOrgAssignment current = assignment;
        visited.add(assignment.getEmployeeId());
        while (candidates.size() < rule.getMaxResults()) {
            current = managerAssignment(rule.getTenantId(), current);
            if (current == null) {
                break;
            }
            if (!visited.add(current.getEmployeeId())) {
                return managerCycle(rule);
            }
            addEmployeeCandidate(rule.getTenantId(), current.getEmployeeId(), candidates);
        }
        if (candidates.isEmpty()) {
            return result(rule, "NOT_FOUND", "找不到任何逐級直屬主管", List.of());
        }
        return result(rule, "RESOLVED", "已依直屬主管配置逐級解析",
                List.copyOf(candidates.values()));
    }

    private FmResolverPreviewView levelHeadChain(
            FmTaskAssignmentRule rule,
            String orgUnitId) throws ServiceException {
        Map<String, FmResolverCandidateView> candidates = new LinkedHashMap<>();
        Set<String> visited = new HashSet<>();
        String currentId = orgUnitId;
        while (StringUtils.isNotBlank(currentId) && visited.add(currentId)
                && candidates.size() < rule.getMaxResults()) {
            FmOrgUnitHead head = firstOrgUnitHead(rule.getTenantId(), currentId);
            if (head != null) {
                addEmployeeCandidate(rule.getTenantId(), head.getEmployeeId(), candidates);
            }
            FmOrgUnitVersion unit = currentOrgUnit(rule.getTenantId(), currentId);
            currentId = unit == null ? null : unit.getParentOrgUnitId();
        }
        if (candidates.isEmpty()) {
            return result(rule, "NOT_FOUND", "組織鏈上沒有啟用中的單位主管", List.of());
        }
        return result(rule, "RESOLVED", "已由所屬單位向上逐級解析主管",
                List.copyOf(candidates.values()));
    }

    private FmResolverPreviewView directManager(
            FmTaskAssignmentRule rule,
            FmEmployeeOrgAssignment assignment) throws ServiceException {
        FmEmployeeOrgAssignment manager = managerAssignment(rule.getTenantId(), assignment);
        if (manager == null) {
            return result(rule, "NOT_FOUND", "直屬主管的部門配置不存在或未啟用", List.of());
        }
        return employeeResult(rule, manager.getEmployeeId(), "已解析直屬主管");
    }

    private FmResolverPreviewView orgUnitHead(
            FmTaskAssignmentRule rule,
            String orgUnitId) throws ServiceException {
        FmOrgUnitHead head = firstOrgUnitHead(rule.getTenantId(), orgUnitId);
        if (head == null) {
            return result(rule, "NOT_FOUND", "申請人所屬單位沒有啟用中的主管", List.of());
        }
        return employeeResult(rule, head.getEmployeeId(), "已解析申請人所屬單位主管");
    }

    private FmOrgUnitHead firstOrgUnitHead(String tenantId, String orgUnitId)
            throws ServiceException {
        Map<String, Object> parameters = activeParameters(tenantId);
        parameters.put("orgUnitId", orgUnitId);
        List<FmOrgUnitHead> heads = orgUnitHeadService.selectListByParams(parameters,
                "PRIORITY,ORG_UNIT_HEAD_ID", "ASC").getValue().stream()
                .filter(head -> isEffective(head.getEffectiveFrom(), head.getEffectiveTo()))
                .sorted(java.util.Comparator
                        .comparingInt((FmOrgUnitHead head) -> headTypeOrder(head.getHeadType()))
                        .thenComparing(FmOrgUnitHead::getPriority)
                        .thenComparing(FmOrgUnitHead::getOrgUnitHeadId))
                .toList();
        for (FmOrgUnitHead head : heads) {
            if (headTypeOrder(head.getHeadType()) < 3
                    && activeEmployeeById(tenantId, head.getEmployeeId()) != null
                    && effectiveUnitAssignment(tenantId, orgUnitId, head.getEmployeeId()) != null) {
                return head;
            }
        }
        return null;
    }

    private int headTypeOrder(String headType) {
        return switch (headType) {
            case "HEAD" -> 0;
            case "ACTING_HEAD" -> 1;
            case "DEPUTY_HEAD" -> 2;
            default -> 3;
        };
    }

    private FmEmployeeOrgAssignment effectiveUnitAssignment(
            String tenantId, String orgUnitId, String employeeId) throws ServiceException {
        if (StringUtils.isAnyBlank(orgUnitId, employeeId)) {
            return null;
        }
        Map<String, Object> parameters = activeParameters(tenantId);
        parameters.put("orgUnitId", orgUnitId);
        parameters.put("employeeId", employeeId);
        return assignmentService.selectListByParams(parameters, "EMPLOYEE_ORG_ASSIGNMENT_ID", "ASC")
                .getValue().stream()
                .filter(value -> isEffective(value.getEffectiveFrom(), value.getEffectiveTo()))
                .findFirst().orElse(null);
    }

    private FmOrgUnitVersion currentOrgUnit(String tenantId, String orgUnitId)
            throws ServiceException {
        Map<String, Object> parameters = activeParameters(tenantId);
        parameters.put("orgUnitId", orgUnitId);
        return orgUnitVersionService.selectListByParams(parameters, "VERSION_NO", "DESC")
                .getValue().stream()
                .filter(unit -> isEffective(unit.getEffectiveFrom(), unit.getEffectiveTo()))
                .findFirst().orElse(null);
    }

    private void addEmployeeCandidate(
            String tenantId,
            String employeeId,
            Map<String, FmResolverCandidateView> candidates) throws ServiceException {
        FmEmployee employee = activeEmployeeById(tenantId, employeeId);
        if (employee != null) {
            candidates.putIfAbsent(employee.getEmployeeId(), candidate(employee));
        }
    }

    private FmResolverCandidateView candidate(FmEmployee employee) {
        return new FmResolverCandidateView(
                employee.getEmployeeId(), employee.getAccount(), employee.getDisplayName());
    }

    private FmResolverPreviewView employeeResult(
            FmTaskAssignmentRule rule,
            String employeeId,
            String message) throws ServiceException {
        FmEmployee employee = activeEmployeeById(rule.getTenantId(), employeeId);
        if (employee == null) {
            return result(rule, "NOT_FOUND", "主管員工不存在或未啟用", List.of());
        }
        FmResolverCandidateView candidate = new FmResolverCandidateView(
                employee.getEmployeeId(), employee.getAccount(), employee.getDisplayName());
        return result(rule, "RESOLVED", message, List.of(candidate));
    }

    @Override
    public boolean isActiveEmployee(String tenantId, String account) throws ServiceException {
        return activeEmployeeByAccount(tenantId, account) != null;
    }

    private FmEmployee activeEmployeeByAccount(String tenantId, String account)
            throws ServiceException {
        Map<String, Object> parameters = activeParameters(tenantId);
        parameters.put("account", account);
        return employeeService.selectListByParams(parameters).getValue().stream()
                .filter(employee -> isEffective(
                        employee.getEffectiveFrom(), employee.getEffectiveTo()))
                .filter(employee -> hasActiveMembership(tenantId, employee.getAccount()))
                .findFirst().orElse(null);
    }

    private FmEmployee activeEmployeeById(String tenantId, String employeeId)
            throws ServiceException {
        Map<String, Object> parameters = activeParameters(tenantId);
        parameters.put("employeeId", employeeId);
        return employeeService.selectListByParams(parameters).getValue().stream()
                .filter(employee -> isEffective(
                        employee.getEffectiveFrom(), employee.getEffectiveTo()))
                .filter(employee -> hasActiveMembership(tenantId, employee.getAccount()))
                .findFirst().orElse(null);
    }

    private boolean hasActiveMembership(String tenantId, String account) {
        if (StringUtils.isBlank(account)) {
            return false;
        }
        Map<String, Object> parameters = activeParameters(tenantId);
        parameters.put("account", account);
        try {
            List<FmTenantAccount> memberships = tenantAccountService
                    .selectListByParams(parameters).getValue();
            return memberships != null && memberships.stream().anyMatch(value ->
                    isEffective(value.getEffectiveFrom(), value.getEffectiveTo()));
        } catch (ServiceException exception) {
            return false;
        }
    }

    private FmEmployeeOrgAssignment primaryAssignment(String tenantId, String employeeId)
            throws ServiceException {
        Map<String, Object> parameters = activeParameters(tenantId);
        parameters.put("employeeId", employeeId);
        parameters.put("isPrimary", "Y");
        return assignmentService.selectListByParams(parameters).getValue().stream()
                .filter(assignment -> isEffective(
                        assignment.getEffectiveFrom(), assignment.getEffectiveTo()))
                .findFirst().orElse(null);
    }

    FmEmployeeOrgAssignment managerAssignment(String tenantId,
            FmEmployeeOrgAssignment assignment) throws ServiceException {
        if (assignment == null || "NONE".equals(assignment.getManagerSource())) {
            return null;
        }
        String source = assignment.getManagerSource();
        if ("EXPLICIT".equals(source) || StringUtils.isBlank(source)) {
            FmEmployeeOrgAssignment manager = assignmentByBusinessId(
                    tenantId, assignment.getDirectManagerAssignmentId());
            return manager != null && !manager.getEmployeeId().equals(assignment.getEmployeeId())
                    && !manager.getEmployeeOrgAssignmentId()
                    .equals(assignment.getEmployeeOrgAssignmentId()) ? manager : null;
        }
        if (!"ORG_HEAD".equals(source) && !"PARENT_HEAD".equals(source)) {
            return null;
        }
        String managerUnitId = assignment.getOrgUnitId();
        if ("PARENT_HEAD".equals(source)) {
            FmOrgUnitVersion unit = currentOrgUnit(tenantId, managerUnitId);
            managerUnitId = unit == null ? null : unit.getParentOrgUnitId();
        }
        if (StringUtils.isBlank(managerUnitId)) {
            return null;
        }
        Map<String, Object> headParameters = activeParameters(tenantId);
        headParameters.put("orgUnitId", managerUnitId);
        for (FmOrgUnitHead head : orgUnitHeadService.selectListByParams(
                headParameters, "PRIORITY,ORG_UNIT_HEAD_ID", "ASC").getValue()) {
            if (!"HEAD".equals(head.getHeadType())
                    || head.getEmployeeId().equals(assignment.getEmployeeId())
                    || !isEffective(head.getEffectiveFrom(), head.getEffectiveTo())
                    || activeEmployeeById(tenantId, head.getEmployeeId()) == null) {
                continue;
            }
            FmEmployeeOrgAssignment manager = effectiveUnitAssignment(
                    tenantId, managerUnitId, head.getEmployeeId());
            if (manager != null) {
                return manager;
            }
        }
        return null;
    }

    private FmEmployeeOrgAssignment assignmentByBusinessId(
            String tenantId,
            String assignmentId) throws ServiceException {
        if (StringUtils.isBlank(assignmentId)) {
            return null;
        }
        Map<String, Object> parameters = activeParameters(tenantId);
        parameters.put("employeeOrgAssignmentId", assignmentId);
        return assignmentService.selectListByParams(parameters).getValue().stream()
                .filter(assignment -> isEffective(
                        assignment.getEffectiveFrom(), assignment.getEffectiveTo()))
                .findFirst().orElse(null);
    }

    private boolean isEffective(Date effectiveFrom, Date effectiveTo) {
        Date now = new Date();
        return (effectiveFrom == null || !effectiveFrom.after(now))
                && (effectiveTo == null || effectiveTo.after(now));
    }

    private Map<String, Object> activeParameters(String tenantId) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("tenantId", tenantId);
        parameters.put("status", "ACTIVE");
        return parameters;
    }

    private FmResolverPreviewView result(
            FmTaskAssignmentRule rule,
            String status,
            String message,
            List<FmResolverCandidateView> candidates) {
        return new FmResolverPreviewView(rule.getTaskDefKey(), rule.getRuleSeq(),
                rule.getResolverType(), status, message, candidates);
    }
}

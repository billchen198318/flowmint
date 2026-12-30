package org.qifu.fm.logic.impl;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.runtime.ProcessInstance;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.message.BaseSystemMessage;
import org.qifu.base.model.DefaultResult;
import org.qifu.base.model.YesNoKeyProvide;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.domain.runtime.FmFormSubmissionValidator;
import org.qifu.fm.domain.runtime.FmStartFormSelection;
import org.qifu.fm.domain.runtime.FmDocumentNumberService;
import org.qifu.fm.domain.attachment.FmAttachmentBindingService;
import org.qifu.fm.domain.runtime.FmProcessStartPolicyEvaluator;
import org.qifu.fm.domain.runtime.FmSystemFormFields;
import org.qifu.fm.domain.runtime.FmProcessStartPolicyEvaluator.StartSubject;
import org.qifu.fm.domain.runtime.FmProcessStartProxyEvaluator;
import org.qifu.fm.dto.command.FmProcessSubmitCommand;
import org.qifu.fm.dto.command.FmProcessStartCatalogCommand;
import org.qifu.fm.dto.command.FmProcessStartLoadCommand;
import org.qifu.fm.dto.view.FmProcessStartCatalogView;
import org.qifu.fm.dto.view.FmProcessStartApplicantView;
import org.qifu.fm.dto.view.FmProcessStartFormView;
import org.qifu.fm.dto.view.FmProcessStartLoadView;
import org.qifu.fm.dto.view.FmProcessSubmitView;
import org.qifu.fm.dto.view.FmRuntimeTenantView;
import org.qifu.fm.entity.FmApprovalGroupMember;
import org.qifu.fm.entity.FmApprovalGroup;
import org.qifu.fm.entity.FmEmployee;
import org.qifu.fm.entity.FmEmployeeOrgAssignment;
import org.qifu.fm.entity.FmFormData;
import org.qifu.fm.entity.FmFormDef;
import org.qifu.fm.entity.FmFormVersion;
import org.qifu.fm.entity.FmProcessInstance;
import org.qifu.fm.entity.FmOrgUnitVersion;
import org.qifu.fm.entity.FmProcessDef;
import org.qifu.fm.entity.FmProcessCategory;
import org.qifu.fm.entity.FmProcessVersion;
import org.qifu.fm.entity.FmTaskFormRule;
import org.qifu.fm.entity.FmTenant;
import org.qifu.fm.entity.FmTenantAccount;
import org.qifu.fm.flowable.FmTaskAssignmentListener;
import org.qifu.fm.logic.IFmProcessRuntimeLogicService;
import org.qifu.fm.logic.IFmRuntimeAuditLogicService;
import org.qifu.fm.service.IFmApprovalGroupMemberService;
import org.qifu.fm.service.IFmApprovalGroupService;
import org.qifu.fm.service.IFmEmployeeOrgAssignmentService;
import org.qifu.fm.service.IFmEmployeeService;
import org.qifu.fm.service.IFmFormDataService;
import org.qifu.fm.service.IFmFormDefService;
import org.qifu.fm.service.IFmFormVersionService;
import org.qifu.fm.service.IFmProcessInstanceService;
import org.qifu.fm.service.IFmOrgUnitVersionService;
import org.qifu.fm.service.IFmProcessDefService;
import org.qifu.fm.service.IFmProcessCategoryService;
import org.qifu.fm.service.IFmProcessStartPolicyService;
import org.qifu.fm.service.IFmProcessStartProxyService;
import org.qifu.fm.service.IFmProcessVersionService;
import org.qifu.fm.service.IFmTaskFormRuleService;
import org.qifu.fm.service.IFmTenantAccountService;
import org.qifu.fm.service.IFmTenantService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

@Service
@Transactional(readOnly = true)
public class FmProcessRuntimeLogicServiceImpl
        implements IFmProcessRuntimeLogicService {

    private final IFmProcessVersionService processVersionService;
    private final IFmProcessDefService processDefService;
    private final IFmProcessCategoryService processCategoryService;
    private final IFmFormVersionService formVersionService;
    private final IFmFormDefService formDefService;
    private final IFmEmployeeService employeeService;
    private final IFmEmployeeOrgAssignmentService assignmentService;
    private final IFmOrgUnitVersionService orgUnitVersionService;
    private final IFmFormDataService formDataService;
    private final IFmProcessInstanceService processInstanceService;
    private final IFmProcessStartPolicyService startPolicyService;
    private final IFmApprovalGroupMemberService approvalGroupMemberService;
    private final IFmApprovalGroupService approvalGroupService;
    private final FmProcessStartPolicyEvaluator startPolicyEvaluator;
    private final IFmProcessStartProxyService startProxyService;
    private final FmProcessStartProxyEvaluator startProxyEvaluator;
    private final IFmTaskFormRuleService taskFormRuleService;
    private final IFmTenantAccountService tenantAccountService;
    private final IFmTenantService tenantService;
    private final FmFormSubmissionValidator formSubmissionValidator;
    private final IFmRuntimeAuditLogicService runtimeAuditService;
    private final RuntimeService runtimeService;
    private final ObjectMapper objectMapper;
    private final FmAttachmentBindingService attachmentBindingService;
    private final FmDocumentNumberService documentNumberService;

    public FmProcessRuntimeLogicServiceImpl(
            IFmProcessVersionService processVersionService,
            IFmProcessDefService processDefService,
            IFmProcessCategoryService processCategoryService,
            IFmFormVersionService formVersionService,
            IFmFormDefService formDefService,
            IFmEmployeeService employeeService,
            IFmEmployeeOrgAssignmentService assignmentService,
            IFmOrgUnitVersionService orgUnitVersionService,
            IFmFormDataService formDataService,
            IFmProcessInstanceService processInstanceService,
            IFmProcessStartPolicyService startPolicyService,
            IFmApprovalGroupMemberService approvalGroupMemberService,
            IFmApprovalGroupService approvalGroupService,
            FmProcessStartPolicyEvaluator startPolicyEvaluator,
            IFmProcessStartProxyService startProxyService,
            FmProcessStartProxyEvaluator startProxyEvaluator,
            IFmTaskFormRuleService taskFormRuleService,
            IFmTenantAccountService tenantAccountService,
            IFmTenantService tenantService,
            FmFormSubmissionValidator formSubmissionValidator,
            IFmRuntimeAuditLogicService runtimeAuditService,
            RuntimeService runtimeService,
            ObjectMapper objectMapper,
            FmAttachmentBindingService attachmentBindingService,
            FmDocumentNumberService documentNumberService) {
        this.processVersionService = processVersionService;
        this.processDefService = processDefService;
        this.processCategoryService = processCategoryService;
        this.formVersionService = formVersionService;
        this.formDefService = formDefService;
        this.employeeService = employeeService;
        this.assignmentService = assignmentService;
        this.orgUnitVersionService = orgUnitVersionService;
        this.formDataService = formDataService;
        this.processInstanceService = processInstanceService;
        this.startPolicyService = startPolicyService;
        this.approvalGroupMemberService = approvalGroupMemberService;
        this.approvalGroupService = approvalGroupService;
        this.startPolicyEvaluator = startPolicyEvaluator;
        this.startProxyService = startProxyService;
        this.startProxyEvaluator = startProxyEvaluator;
        this.taskFormRuleService = taskFormRuleService;
        this.tenantAccountService = tenantAccountService;
        this.tenantService = tenantService;
        this.formSubmissionValidator = formSubmissionValidator;
        this.runtimeAuditService = runtimeAuditService;
        this.runtimeService = runtimeService;
        this.objectMapper = objectMapper;
        this.attachmentBindingService = attachmentBindingService;
        this.documentNumberService = documentNumberService;
    }

    @Override
    public DefaultResult<List<FmRuntimeTenantView>> tenants()
            throws ServiceException {
        String account = UserUtils.getCurrentUser().getUsername();
        Map<String, Object> membershipParameters = new HashMap<>();
        membershipParameters.put("account", account);
        membershipParameters.put("status", "ACTIVE");
        Map<String, FmTenantAccount> memberships = tenantAccountService
                .selectListByParams(membershipParameters).getValue().stream()
                .filter(value -> isEffective(
                        value.getEffectiveFrom(), value.getEffectiveTo()))
                .collect(Collectors.toMap(
                        FmTenantAccount::getTenantId,
                        value -> value,
                        (first, ignored) -> first,
                        LinkedHashMap::new));
        if (memberships.isEmpty()) {
            return success(List.of());
        }
        Map<String, Object> tenantParameters = new HashMap<>();
        tenantParameters.put("status", "ACTIVE");
        List<FmRuntimeTenantView> values = tenantService
                .selectListByParams(tenantParameters, "TENANT_NAME", "ASC")
                .getValue().stream()
                .filter(value -> memberships.containsKey(value.getTenantId()))
                .map(value -> tenantView(value, memberships.get(value.getTenantId())))
                .toList();
        return success(values);
    }

    @Override
    public DefaultResult<List<FmProcessStartApplicantView>> applicants(String tenantId)
            throws ServiceException {
        if (StringUtils.isBlank(tenantId)) {
            throw new ServiceException(BaseSystemMessage.parameterIncorrect());
        }
        String initiatorAccount = UserUtils.getCurrentUser().getUsername();
        validateTenantMembership(tenantId, initiatorAccount);
        FmEmployee starter = activeApplicant(tenantId, initiatorAccount);
        Map<String, FmEmployee> employees = new LinkedHashMap<>();
        employees.put(initiatorAccount, starter);

        Map<String, Object> proxyParameters = activeParameters(tenantId);
        proxyParameters.put("proxyAccount", initiatorAccount);
        startProxyService.selectListByParams(proxyParameters).getValue().stream()
                .filter(value -> isEffective(
                        value.getEffectiveFrom(), value.getEffectiveTo()))
                .map(value -> value.getPrincipalAccount())
                .distinct()
                .forEach(account -> {
                    try {
                        employees.put(account, activeApplicant(tenantId, account));
                    } catch (ServiceException ignored) {
                        // Expired or inactive principals are not valid applicant options.
                    }
                });

        List<FmProcessStartApplicantView> values = employees.values().stream()
                .map(employee -> applicantView(
                        tenantId, employee, initiatorAccount))
                .sorted((first, second) -> {
                    if (first.self() != second.self()) {
                        return first.self() ? -1 : 1;
                    }
                    return first.displayName().compareTo(second.displayName());
                })
                .toList();
        return success(values);
    }

    private FmProcessStartApplicantView applicantView(
            String tenantId, FmEmployee employee, String initiatorAccount) {
        String orgUnitName = null;
        try {
            FmEmployeeOrgAssignment assignment = primaryAssignment(
                    tenantId, employee.getEmployeeId());
            FmOrgUnitVersion orgUnit = activeOrgUnit(
                    tenantId, assignment.getOrgUnitId());
            orgUnitName = orgUnit == null ? null : orgUnit.getUnitName();
        } catch (ServiceException ignored) {
            // Catalog remains responsible for final start authorization.
        }
        return new FmProcessStartApplicantView(
                employee.getAccount(),
                StringUtils.defaultIfBlank(
                        employee.getDisplayName(), employee.getAccount()),
                orgUnitName,
                initiatorAccount.equals(employee.getAccount()));
    }

    private FmOrgUnitVersion activeOrgUnit(String tenantId, String orgUnitId) {
        Map<String, Object> parameters = activeParameters(tenantId);
        parameters.put("orgUnitId", orgUnitId);
        return orgUnitVersionService.selectListByParams(
                parameters, "VERSION_NO", "DESC").getValue().stream()
                .filter(value -> isEffective(
                        value.getEffectiveFrom(), value.getEffectiveTo()))
                .findFirst().orElse(null);
    }

    @Override
    public DefaultResult<List<FmProcessStartCatalogView>> catalog(
            FmProcessStartCatalogCommand command) throws ServiceException {
        if (command == null || StringUtils.isAnyBlank(
                command.tenantId(), command.ownerAccount())) {
            throw new ServiceException(BaseSystemMessage.parameterIncorrect());
        }
        String initiatorAccount = UserUtils.getCurrentUser().getUsername();
        validateTenantMembership(command.tenantId(), initiatorAccount);
        activeApplicant(command.tenantId(), initiatorAccount);
        FmEmployee applicant = activeApplicant(
                command.tenantId(), command.ownerAccount());
        Map<String, Object> parameters = processDefParameters(command.tenantId());
        Map<String, Object> categoryParameters = activeParameters(command.tenantId());
        Map<String, FmProcessCategory> categories = processCategoryService
                .selectListByParams(categoryParameters).getValue().stream()
                .collect(Collectors.toMap(
                        FmProcessCategory::getCategoryCode,
                        value -> value,
                        (first, ignored) -> first));
        List<FmProcessStartCatalogView> values = new ArrayList<>();
        for (FmProcessDef processDef : processDefService
                .selectListByParams(parameters, "PROCESS_NAME", "ASC").getValue()) {
            if (!isStartableProcessDef(processDef)) {
                continue;
            }
            try {
                FmProcessVersion version = publishedProcessVersion(
                        command.tenantId(), processDef.getProcessDefId());
                authorizeProxy(
                        command.tenantId(), processDef.getProcessDefId(),
                        command.ownerAccount(), initiatorAccount);
                authorizeStart(
                        command.tenantId(), processDef.getProcessDefId(),
                        version, applicant);
                startForms(command.tenantId(), version);
                FmProcessCategory category = categories.get(processDef.getCategory());
                if (category == null) {
                    throw new ServiceException("流程分類不存在或未啟用");
                }
                values.add(new FmProcessStartCatalogView(
                        processDef.getProcessDefId(),
                        processDef.getProcessKey(),
                        processDef.getProcessName(),
                        category.getCategoryCode(),
                        category.getCategoryLabel(),
                        category.getIconCode(),
                        Objects.requireNonNullElse(category.getSortOrder(), 0),
                        Objects.requireNonNullElse(processDef.getProcessSortOrder(), 0),
                        processDef.getDescription(),
                        version.getVersionNo()));
            } catch (ServiceException ignored) {
                // Catalog only exposes processes that are currently startable.
            }
        }
        values.sort((first, second) -> {
            int categoryOrder = first.categorySortOrder().compareTo(
                    second.categorySortOrder());
            if (categoryOrder != 0) {
                return categoryOrder;
            }
            int processOrder = first.processSortOrder().compareTo(
                    second.processSortOrder());
            if (processOrder != 0) {
                return processOrder;
            }
            return first.processName().compareTo(second.processName());
        });
        return success(List.copyOf(values));
    }

    private FmRuntimeTenantView tenantView(
            FmTenant tenant, FmTenantAccount membership) {
        return new FmRuntimeTenantView(
                tenant.getTenantId(),
                tenant.getTenantCode(),
                tenant.getTenantName(),
                "Y".equals(membership.getIsDefault()));
    }

    @Override
    public DefaultResult<FmProcessStartLoadView> loadStart(FmProcessStartLoadCommand command)
            throws ServiceException {
        if (command == null || StringUtils.isAnyBlank(
                command.tenantId(), command.processDefId(), command.ownerAccount())) {
            throw new ServiceException(BaseSystemMessage.parameterIncorrect());
        }
        String initiatorAccount = UserUtils.getCurrentUser().getUsername();
        validateTenantMembership(command.tenantId(), initiatorAccount);
        FmProcessVersion processVersion = publishedProcessVersion(
                command.tenantId(), command.processDefId());
        FmProcessDef processDef = activeProcessDef(
                command.tenantId(), command.processDefId());
        FmEmployee applicant = activeApplicant(
                command.tenantId(), command.ownerAccount());
        activeApplicant(command.tenantId(), initiatorAccount);
        authorizeProxy(
                command.tenantId(), command.processDefId(),
                command.ownerAccount(), initiatorAccount);
        authorizeStart(
                command.tenantId(), command.processDefId(),
                processVersion, applicant);
        return success(new FmProcessStartLoadView(
                command.processDefId(),
                processVersion.getVersionNo(),
                processDef.getProcessKey(),
                processDef.getProcessName(),
                command.ownerAccount(),
                startForms(command.tenantId(), processVersion)));
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public DefaultResult<FmProcessSubmitView> submit(FmProcessSubmitCommand command)
            throws ServiceException {
		return submitAs(command, UserUtils.getCurrentUser().getUsername());
	}

	@Override
	@Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
	public DefaultResult<FmProcessSubmitView> submitAs(FmProcessSubmitCommand command,
			String initiatorAccount) throws ServiceException {
        validate(command);
		if (StringUtils.isBlank(initiatorAccount)) {
			throw new ServiceException(BaseSystemMessage.parameterIncorrect());
		}
        // Replaying a submission also reads tenant-scoped document information.
        validateTenantMembership(command.tenantId(), initiatorAccount);
        FmProcessSubmitView existing = existingSubmission(command, initiatorAccount);
        if (existing != null) {
            return success(existing);
        }
        FmProcessVersion processVersion = publishedProcessVersion(
                command.tenantId(), command.processDefId());
        requireExpectedProcessVersion(command, processVersion);
        ensureFormBound(command, processVersion);
        FmFormVersion formVersion = publishedFormVersion(command);
        FmEmployee applicant = activeApplicant(command.tenantId(), command.ownerAccount());
        activeApplicant(command.tenantId(), initiatorAccount);
        authorizeProxy(
                command.tenantId(), command.processDefId(),
                command.ownerAccount(), initiatorAccount);
        if (!initiatorAccount.equals(applicant.getAccount())) {
            validateTenantMembership(command.tenantId(), applicant.getAccount());
        }
        FmEmployeeOrgAssignment assignment = selectedOrPrimaryAssignment(
                command.tenantId(),
                applicant,
                command.formData());
        formSubmissionValidator.validate(formVersion.getSchemaContent(), command.formData(),
                applicant.getAccount(), assignment.getEmployeeOrgAssignmentId());
        authorizeStart(
                command.tenantId(), command.processDefId(),
                processVersion, applicant);
        activeFormDef(command.tenantId(), command.formId());
        FmProcessDef processDef = activeProcessDef(
                command.tenantId(), command.processDefId());
        Date now = new Date();
        String businessKey = UUID.randomUUID().toString();
        String documentNumber = nextDocumentNumber(
                processDef, command.tenantId(), initiatorAccount, now);
        FmFormData formData = insertFormData(
                command,
                assignment,
                businessKey,
                documentNumber,
                now);
        ProcessInstance flowableInstance = runtimeService.startProcessInstanceById(
                processVersion.getFlowableProcessDefId(),
                businessKey,
                runtimeVariables(
                        command, processVersion, assignment, formData, businessKey,
						initiatorAccount));
        FmProcessInstance processInstance = insertProcessInstance(
                command,
                processVersion,
                assignment,
                formData,
                flowableInstance,
                businessKey,
                documentNumber,
                initiatorAccount,
                now);
        runtimeAuditService.recordSubmit(
                command.tenantId(),
                processInstance.getProcessInstanceId(),
                formData,
                initiatorAccount,
                command.ownerAccount(),
                now);
        attachmentBindingService.bind(
                command.tenantId(), command.uploadSessionId(), initiatorAccount,
                command.formId(), command.formVersionNo(), formData.getFormDataId(), now,
                formVersion.getSchemaContent(), command.formData());
        return success(new FmProcessSubmitView(
                businessKey,
                documentNumber,
                formData.getFormDataId(),
                processInstance.getProcessInstanceId(),
                processInstance.getInstanceStatus()));
    }

    private void validate(FmProcessSubmitCommand command) throws ServiceException {
        if (command == null
                || StringUtils.isAnyBlank(
                        command.tenantId(),
                        command.processDefId(),
                        command.formId(),
                        command.idempotencyKey(),
                        command.ownerAccount())
                || command.formVersionNo() == null
                || command.processVersionNo() == null
                || command.formData() == null) {
            throw new ServiceException(BaseSystemMessage.parameterIncorrect());
        }
    }

    private FmProcessVersion publishedProcessVersion(String tenantId, String processDefId)
            throws ServiceException {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("tenantId", tenantId);
        parameters.put("processDefId", processDefId);
        parameters.put("versionStatus", "PUBLISHED");
        FmProcessVersion version = processVersionService
                .selectListByParams(parameters, "VERSION_NO", "DESC")
                .getValue().stream().findFirst().orElse(null);
        if (version == null || StringUtils.isBlank(version.getFlowableProcessDefId())) {
            throw new ServiceException("流程尚未發布或缺少 Flowable 部署資訊");
        }
        return version;
    }

    private FmFormVersion publishedFormVersion(FmProcessSubmitCommand command)
            throws ServiceException {
        return publishedFormVersion(
                command.tenantId(), command.formId(), command.formVersionNo());
    }

    private FmFormVersion publishedFormVersion(
            String tenantId, String formId, Integer formVersionNo)
            throws ServiceException {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("tenantId", tenantId);
        parameters.put("formId", formId);
        parameters.put("versionNo", formVersionNo);
        return formVersionService.selectListByParams(parameters).getValue().stream()
                .filter(version -> Set.of("PUBLISHED", "RETIRED")
                        .contains(version.getVersionStatus()))
                .findFirst()
                .orElseThrow(() -> new ServiceException("指定表單版本尚未發布或已失效"));
    }

    private FmProcessDef activeProcessDef(String tenantId, String processDefId)
            throws ServiceException {
        Map<String, Object> parameters = processDefParameters(tenantId);
        parameters.put("processDefId", processDefId);
        FmProcessDef processDef = processDefService.selectListByParams(parameters).getValue().stream()
                .filter(this::isStartableProcessDef)
                .findFirst()
                .orElseThrow(() -> new ServiceException("找不到可發起的流程主檔"));
        Map<String, Object> categoryParameters = activeParameters(tenantId);
        categoryParameters.put("categoryCode", processDef.getCategory());
        if (processCategoryService.selectListByParams(categoryParameters).getValue().isEmpty()) {
            throw new ServiceException("流程分類不存在或未啟用");
        }
        return processDef;
    }

    private String nextDocumentNumber(
            FmProcessDef processDef, String tenantId, String account, Date now)
            throws ServiceException {
        if (StringUtils.isBlank(processDef.getDocumentType())) {
            return null;
        }
        Map<String, Object> parameters = activeParameters(tenantId);
        FmTenant tenant = tenantService.selectListByParams(parameters).getValue().stream()
                .findFirst()
                .orElseThrow(() -> new ServiceException("找不到啟用的 Tenant"));
        return documentNumberService.nextNumber(
                tenantId,
                tenant.getTenantCode(),
                tenant.getDefaultTimezone(),
                processDef.getDocumentType(),
                account,
                now);
    }

    private List<FmProcessStartFormView> startForms(
            String tenantId, FmProcessVersion processVersion) throws ServiceException {
        Map<String, List<String>> taskKeysByForm = new LinkedHashMap<>();
        Map<String, FmTaskFormRule> rulesByForm = new LinkedHashMap<>();
        List<FmTaskFormRule> rules = taskFormRuleService.findByVersion(
                tenantId,
                processVersion.getProcessDefId(),
                processVersion.getVersionNo());
        for (FmTaskFormRule rule : rules) {
            String key = rule.getFormId() + ":" + rule.getFormVersionNo();
            rulesByForm.putIfAbsent(key, rule);
            taskKeysByForm.computeIfAbsent(key, ignored -> new ArrayList<>())
                    .add(rule.getTaskDefKey());
        }
        List<FmTaskFormRule> selected = FmStartFormSelection.select(rules, objectMapper);
        Set<String> selectedKeys = selected.stream()
                .map(rule -> rule.getFormId() + ":" + rule.getFormVersionNo())
                .collect(Collectors.toSet());
        List<FmProcessStartFormView> forms = new ArrayList<>();
        for (Map.Entry<String, FmTaskFormRule> entry : rulesByForm.entrySet()) {
            if (!selectedKeys.contains(entry.getKey())) {
                continue;
            }
            FmTaskFormRule rule = entry.getValue();
            FmFormVersion version = publishedFormVersion(
                    tenantId, rule.getFormId(), rule.getFormVersionNo());
            FmFormDef formDef = activeFormDef(tenantId, rule.getFormId());
            forms.add(new FmProcessStartFormView(
                    rule.getFormId(),
                    rule.getFormVersionNo(),
                    formDef.getFormCode(),
                    formDef.getFormName(),
                    version.getSchemaContent(),
                    version.getUiSchemaContent(),
                    version.getCustomScriptContent(),
                    List.copyOf(taskKeysByForm.get(entry.getKey()))));
        }
        return List.copyOf(forms);
    }

    private FmFormDef activeFormDef(String tenantId, String formId)
            throws ServiceException {
        Map<String, Object> parameters = processDefParameters(tenantId);
        parameters.put("formId", formId);
        return formDefService.selectListByParams(parameters).getValue().stream()
                .filter(formDef -> Set.of("PUBLISHED", "DRAFT").contains(formDef.getStatus()))
                .findFirst()
                .orElseThrow(() -> new ServiceException("找不到流程綁定的表單主檔"));
    }

    private void requireActiveTenant(String tenantId) throws ServiceException {
        if (tenantService.selectListByParams(activeParameters(tenantId)).getValue().stream()
                .noneMatch(tenant -> tenantId.equals(tenant.getTenantId())
                        && "ACTIVE".equals(tenant.getStatus()))) {
            throw new ServiceException("Tenant is inactive or unavailable");
        }
    }

    private void validateTenantMembership(String tenantId, String account)
            throws ServiceException {
        requireActiveTenant(tenantId);
        Map<String, Object> parameters = activeParameters(tenantId);
        parameters.put("account", account);
        List<FmTenantAccount> memberships = tenantAccountService
                .selectListByParams(parameters).getValue();
        Date now = new Date();
        if (memberships == null || memberships.stream().noneMatch(value ->
                (value.getEffectiveFrom() == null || !value.getEffectiveFrom().after(now))
                        && (value.getEffectiveTo() == null
                                || value.getEffectiveTo().after(now)))) {
            throw new ServiceException("目前帳號不屬於指定 Tenant");
        }
    }

    private void ensureFormBound(
            FmProcessSubmitCommand command,
            FmProcessVersion processVersion) throws ServiceException {
        List<FmTaskFormRule> rules = taskFormRuleService.findByVersion(
                command.tenantId(),
                command.processDefId(),
                processVersion.getVersionNo());
        boolean bound = FmStartFormSelection.select(rules, objectMapper).stream()
                .anyMatch(rule -> command.formId().equals(rule.getFormId())
                        && command.formVersionNo().equals(rule.getFormVersionNo()));
        if (!bound) {
            throw new ServiceException(
                    "送出的表單版本未綁定至指定的流程版本");
        }
    }

    private FmEmployee activeApplicant(String tenantId, String account)
            throws ServiceException {
        Map<String, Object> parameters = activeParameters(tenantId);
        parameters.put("account", account);
        return employeeService.selectListByParams(parameters).getValue().stream()
                .filter(value -> isEffective(value.getEffectiveFrom(), value.getEffectiveTo()))
                .findFirst()
                .orElseThrow(() -> new ServiceException("申請人不存在、未啟用或不在有效期間"));
    }

    private FmEmployeeOrgAssignment primaryAssignment(String tenantId, String employeeId)
            throws ServiceException {
        Map<String, Object> parameters = activeParameters(tenantId);
        parameters.put("employeeId", employeeId);
        parameters.put("isPrimary", "Y");
        return assignmentService.selectListByParams(parameters).getValue().stream()
                .filter(value -> isEffective(value.getEffectiveFrom(), value.getEffectiveTo()))
                .findFirst()
                .orElseThrow(() -> new ServiceException("申請人沒有有效的主要任職配置"));
    }

    private FmEmployeeOrgAssignment selectedOrPrimaryAssignment(
            String tenantId,
            FmEmployee applicant,
            Map<String, Object> formData) throws ServiceException {
        String formApplicantAccount = StringUtils.trimToNull(
                Objects.toString(formData.get(FmSystemFormFields.APPLICANT_ACCOUNT), null));
        if (formApplicantAccount != null
                && !applicant.getAccount().equals(formApplicantAccount)) {
            throw new ServiceException("表單申請人與送單申請人不一致");
        }
        String assignmentId = StringUtils.trimToNull(
                Objects.toString(
                        formData.get(FmSystemFormFields.APPLICANT_ASSIGNMENT_ID), null));
        if (assignmentId == null) {
            return primaryAssignment(tenantId, applicant.getEmployeeId());
        }
        Map<String, Object> parameters = activeParameters(tenantId);
        parameters.put("employeeId", applicant.getEmployeeId());
        parameters.put("employeeOrgAssignmentId", assignmentId);
        FmEmployeeOrgAssignment assignment = assignmentService
                .selectListByParams(parameters).getValue().stream()
                .filter(value -> isEffective(
                        value.getEffectiveFrom(), value.getEffectiveTo()))
                .findFirst()
                .orElseThrow(() -> new ServiceException(
                        "申請部門不是申請人的有效任職"));
        String submittedOrgUnitId = StringUtils.trimToNull(
                Objects.toString(formData.get(FmSystemFormFields.APPLICANT_ORG_ID), null));
        if (submittedOrgUnitId != null
                && !assignment.getOrgUnitId().equals(submittedOrgUnitId)) {
            throw new ServiceException("申請部門與所選任職不一致");
        }
        return assignment;
    }

    private void authorizeStart(
            String tenantId,
            String processDefId,
            FmProcessVersion processVersion,
            FmEmployee applicant) throws ServiceException {
        Map<String, Object> assignmentParameters = activeParameters(tenantId);
        assignmentParameters.put("employeeId", applicant.getEmployeeId());
        Set<String> orgUnitIds = assignmentService
                .selectListByParams(assignmentParameters).getValue().stream()
                .filter(value -> isEffective(value.getEffectiveFrom(), value.getEffectiveTo()))
                .map(FmEmployeeOrgAssignment::getOrgUnitId)
                .collect(Collectors.toSet());

        Map<String, Object> groupParameters = activeParameters(tenantId);
        groupParameters.put("employeeId", applicant.getEmployeeId());
        Set<String> activeGroupIds = approvalGroupService
                .selectListByParams(activeParameters(tenantId)).getValue().stream()
                .map(FmApprovalGroup::getApprovalGroupId)
                .collect(Collectors.toSet());
        Set<String> groupIds = approvalGroupMemberService
                .selectListByParams(groupParameters).getValue().stream()
                .filter(value -> isEffective(value.getEffectiveFrom(), value.getEffectiveTo()))
                .map(FmApprovalGroupMember::getApprovalGroupId)
                .filter(activeGroupIds::contains)
                .collect(Collectors.toSet());

        boolean allowed = startPolicyEvaluator.isAllowed(
                startPolicyService.findByVersion(
                        tenantId,
                        processDefId,
                        processVersion.getVersionNo()),
                new StartSubject(applicant.getAccount(), orgUnitIds, groupIds));
        if (!allowed) {
            throw new ServiceException("申請人沒有此流程的起單權限");
        }
    }

    private void authorizeProxy(
            String tenantId,
            String processDefId,
            String ownerAccount,
            String initiatorAccount)
            throws ServiceException {
        if (initiatorAccount.equals(ownerAccount)) {
            return;
        }
        Map<String, Object> parameters = activeParameters(tenantId);
        parameters.put("principalAccount", ownerAccount);
        parameters.put("proxyAccount", initiatorAccount);
        boolean authorized = startProxyEvaluator.isAuthorized(
                initiatorAccount,
                ownerAccount,
                processDefId,
                startProxyService.selectListByParams(parameters).getValue(),
                new Date());
        if (!authorized) {
            throw new ServiceException("目前登入者沒有替此申請人代起單的授權");
        }
    }

    private FmProcessSubmitView existingSubmission(
            FmProcessSubmitCommand command,
            String initiatorAccount) throws ServiceException {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("tenantId", command.tenantId());
        parameters.put("idempotencyKey", command.idempotencyKey());
        List<FmFormData> formDataValues = formDataService
                .selectListByParams(parameters).getValue();
        if (formDataValues.isEmpty()) {
            return null;
        }
        if (formDataValues.size() != 1) {
            throw new ServiceException("Idempotency-Key 對應到多筆表單資料");
        }
        FmFormData formData = formDataValues.getFirst();
        parameters.clear();
        parameters.put("tenantId", command.tenantId());
        parameters.put("businessKey", formData.getBusinessKey());
        List<FmProcessInstance> processValues = processInstanceService
                .selectListByParams(parameters).getValue();
        if (processValues.size() != 1) {
            throw new ServiceException("Idempotency key 已被不完整的資料佔用");
        }
        FmProcessInstance process = processValues.getFirst();
        boolean sameRequest = command.processDefId().equals(process.getProcessDefId())
                && command.processVersionNo().equals(process.getProcessVersionNo())
                && command.formId().equals(formData.getFormId())
                && command.formVersionNo().equals(formData.getFormVersionNo())
                && command.ownerAccount().equals(formData.getOwnerAccount())
                && initiatorAccount.equals(process.getInitiatorAccount())
                && formData.getFormDataId().equals(process.getFormDataId())
                && sameJson(runtimeAuditService.originalSubmissionContent(
                        command.tenantId(), process.getProcessInstanceId(), formData.getFormDataId()),
                        command.formData());
        if (!sameRequest) {
            throw new ServiceException(
                    "Idempotency key 已由另一筆不同的送單請求使用");
        }
        return new FmProcessSubmitView(
                formData.getBusinessKey(),
                formData.getDocumentNumber(),
                formData.getFormDataId(),
                process.getProcessInstanceId(),
                process.getInstanceStatus());
    }

    private boolean sameJson(String storedContent, Map<String, Object> submittedData) {
        try {
            return objectMapper.readTree(storedContent)
                    .equals(objectMapper.valueToTree(submittedData));
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private FmFormData insertFormData(
            FmProcessSubmitCommand command,
            FmEmployeeOrgAssignment assignment,
            String businessKey,
            String documentNumber,
            Date now) {
        FmFormData value = new FmFormData();
        value.setTenantId(command.tenantId());
        value.setFormDataId(UUID.randomUUID().toString());
        value.setFormId(command.formId());
        value.setFormVersionNo(command.formVersionNo());
        value.setBusinessKey(businessKey);
        value.setDocumentNumber(documentNumber);
        value.setIdempotencyKey(command.idempotencyKey());
        value.setOwnerAccount(command.ownerAccount());
        value.setOwnerOrgUnitId(assignment.getOrgUnitId());
        value.setDataContent(objectMapper.writeValueAsString(command.formData()));
        value.setDataStatus("SUBMITTED");
        value.setRevisionNo(1);
        value.setLockVersion(0);
        value.setSubmittedDate(now);
        formDataService.insert(value);
        return value;
    }

    private Map<String, Object> runtimeVariables(
            FmProcessSubmitCommand command,
            FmProcessVersion processVersion,
            FmEmployeeOrgAssignment assignment,
            FmFormData formData,
            String businessKey,
			String initiatorAccount) {
        Map<String, Object> variables = new HashMap<>();
        variables.put(FmTaskAssignmentListener.VARIABLE_TENANT_ID, command.tenantId());
        variables.put(FmTaskAssignmentListener.VARIABLE_PROCESS_DEF_ID,
                command.processDefId());
        variables.put(FmTaskAssignmentListener.VARIABLE_PROCESS_VERSION_NO,
                processVersion.getVersionNo());
        variables.put(FmTaskAssignmentListener.VARIABLE_INITIATOR_ACCOUNT,
                command.ownerAccount());
        variables.put(FmTaskAssignmentListener.VARIABLE_INITIATOR_ORG_UNIT_ID,
                assignment.getOrgUnitId());
        variables.put(FmTaskAssignmentListener.VARIABLE_FORM_DATA, command.formData());
        variables.put(FmTaskAssignmentListener.VARIABLE_FORM_DATA_ID,
                formData.getFormDataId());
        variables.put("flowmintBusinessKey", businessKey);
		variables.put("flowmintStarterAccount", initiatorAccount);
        return variables;
    }

    private FmProcessInstance insertProcessInstance(
            FmProcessSubmitCommand command,
            FmProcessVersion processVersion,
            FmEmployeeOrgAssignment assignment,
            FmFormData formData,
            ProcessInstance flowableInstance,
            String businessKey,
            String documentNumber,
            String initiatorAccount,
            Date now) {
        FmProcessInstance value = new FmProcessInstance();
        value.setTenantId(command.tenantId());
        value.setProcessInstanceId(flowableInstance.getId());
        value.setProcessDefId(command.processDefId());
        value.setProcessVersionNo(processVersion.getVersionNo());
        value.setFlowableProcessDefId(processVersion.getFlowableProcessDefId());
        value.setBusinessKey(businessKey);
        value.setDocumentNumber(documentNumber);
        value.setFormDataId(formData.getFormDataId());
        value.setInitiatorAccount(initiatorAccount);
        value.setInitiatorOrgUnitId(assignment.getOrgUnitId());
        value.setStartDate(now);
        // A synchronous end event fires before this process row exists.
        if (flowableInstance.isEnded()) {
            Date ended = new Date();
            value.setInstanceStatus("COMPLETED");
            value.setEndDate(ended);
            formData.setDataStatus("COMPLETED");
            formData.setUuserid(initiatorAccount);
            formData.setUdate(ended);
            formDataService.update(formData);
        } else {
            value.setInstanceStatus("RUNNING");
        }
        processInstanceService.insert(value);
        return value;
    }

    private Map<String, Object> activeParameters(String tenantId) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("tenantId", tenantId);
        parameters.put("status", "ACTIVE");
        return parameters;
    }

    private Map<String, Object> processDefParameters(String tenantId) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("tenantId", tenantId);
        return parameters;
    }

    private void requireExpectedProcessVersion(FmProcessSubmitCommand command,
            FmProcessVersion processVersion) throws ServiceException {
        if (!command.processVersionNo().equals(processVersion.getVersionNo())) {
            throw new ServiceException("流程版本已變更，請重新載入起單頁並確認內容");
        }
    }

    private Map<String, Object> publishedParameters(String tenantId) {
        Map<String, Object> parameters = processDefParameters(tenantId);
        parameters.put("status", "PUBLISHED");
        return parameters;
    }

    private boolean isStartableProcessDef(FmProcessDef processDef) {
        return "PUBLISHED".equals(processDef.getStatus())
                || "DRAFT".equals(processDef.getStatus());
    }

    private boolean isEffective(Date from, Date to) {
        Date now = new Date();
        return (from == null || !from.after(now)) && (to == null || to.after(now));
    }

    private <T> DefaultResult<T> success(T value) {
        DefaultResult<T> result = new DefaultResult<>();
        result.setSuccess(YesNoKeyProvide.YES);
        result.setValue(value);
        return result;
    }
}

package org.qifu.fm.logic.impl;

import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.message.BaseSystemMessage;
import org.qifu.base.model.DefaultResult;
import org.qifu.base.model.YesNoKeyProvide;
import org.qifu.fm.dto.command.FmEmployeeOrgAssignmentCommand;
import org.qifu.fm.dto.view.FmEmployeeOrgAssignmentView;
import org.qifu.fm.dto.view.FmOptionView;
import org.qifu.fm.dto.view.FmOrgUnitView;
import org.qifu.fm.entity.FmEmployee;
import org.qifu.fm.entity.FmEmployeeOrgAssignment;
import org.qifu.fm.entity.FmOrgTitle;
import org.qifu.fm.domain.tenant.FmTenantAccessGuard;
import org.qifu.fm.logic.IFmEmployeeOrgAssignmentLogicService;
import org.qifu.fm.service.IFmEmployeeOrgAssignmentService;
import org.qifu.fm.service.IFmEmployeeService;
import org.qifu.fm.service.IFmOrgTitleService;
import org.qifu.fm.service.IFmOrgUnitVersionService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class FmEmployeeOrgAssignmentLogicServiceImpl implements IFmEmployeeOrgAssignmentLogicService {

	private static final List<String> MANAGER_SOURCES = List.of("ORG_HEAD", "PARENT_HEAD", "EXPLICIT", "NONE");

	private final IFmEmployeeService employeeService;
	private final IFmEmployeeOrgAssignmentService assignmentService;
	private final IFmOrgUnitVersionService orgUnitVersionService;
	private final IFmOrgTitleService titleService;
	private final FmTenantAccessGuard tenantAccessGuard;

	public FmEmployeeOrgAssignmentLogicServiceImpl(IFmEmployeeService employeeService,
			IFmEmployeeOrgAssignmentService assignmentService,
			IFmOrgUnitVersionService orgUnitVersionService,
			IFmOrgTitleService titleService,
			FmTenantAccessGuard tenantAccessGuard) {
		this.employeeService = employeeService;
		this.assignmentService = assignmentService;
		this.orgUnitVersionService = orgUnitVersionService;
		this.titleService = titleService;
		this.tenantAccessGuard = tenantAccessGuard;
	}

	@Override
	public DefaultResult<List<FmEmployeeOrgAssignmentView>> list(String employeeOid) throws ServiceException {
		FmEmployee employee = requiredEmployee(employeeOid);
		List<FmEmployeeOrgAssignment> assignments = assignments(employee);
		Map<String, String> unitLabels = unitLabels(employee.getTenantId());
		Map<String, String> titleLabels = titleLabels(employee.getTenantId());
		Map<String, String> managerLabels = managerLabels(employee.getTenantId());
		List<FmEmployeeOrgAssignmentView> values = assignments.stream()
				.map(value -> new FmEmployeeOrgAssignmentView(
						value.getOid(), value.getEmployeeOrgAssignmentId(), value.getOrgUnitId(),
						unitLabels.getOrDefault(value.getOrgUnitId(), value.getOrgUnitId()), value.getTitleId(),
						titleLabels.getOrDefault(value.getTitleId(), value.getTitleId()), value.getManagerSource(),
						value.getDirectManagerAssignmentId(),
						managerLabels.getOrDefault(value.getDirectManagerAssignmentId(), ""), value.getIsPrimary(),
						value.getStatus(), value.getEffectiveFrom(), value.getEffectiveTo()))
				.toList();
		return success(values);
	}

	@Override
	@Transactional(readOnly = false, rollbackFor = Exception.class)
	public DefaultResult<List<FmEmployeeOrgAssignmentView>> save(FmEmployeeOrgAssignmentCommand command)
			throws ServiceException {
		FmEmployee employee = requiredEmployee(command.employeeOid());
		validate(command, employee);
		FmEmployeeOrgAssignment assignment;
		if (StringUtils.isBlank(command.oid())) {
			assignment = new FmEmployeeOrgAssignment();
			assignment.setTenantId(employee.getTenantId());
			assignment.setEmployeeId(employee.getEmployeeId());
			assignment.setEmployeeOrgAssignmentId(UUID.randomUUID().toString());
		} else {
			assignment = assignmentService.selectByPrimaryKey(command.oid()).getValueEmptyThrowMessage();
			if (!employee.getTenantId().equals(assignment.getTenantId())
					|| !employee.getEmployeeId().equals(assignment.getEmployeeId())) {
				throw new ServiceException(BaseSystemMessage.parameterIncorrect());
			}
		}
		if ("EXPLICIT".equals(command.managerSource())) {
			validateExplicitManager(command, employee, assignment.getEmployeeOrgAssignmentId());
		}
		apply(assignment, command);
		if (StringUtils.isBlank(command.oid())) {
			assignmentService.insert(assignment);
		} else {
			assignmentService.update(assignment);
		}
		return list(employee.getOid());
	}

	@Override
	@Transactional(readOnly = false, rollbackFor = Exception.class)
	public DefaultResult<List<FmEmployeeOrgAssignmentView>> deactivate(String employeeOid, String oid)
			throws ServiceException {
		FmEmployee employee = requiredEmployee(employeeOid);
		FmEmployeeOrgAssignment assignment = assignmentService.selectByPrimaryKey(oid).getValueEmptyThrowMessage();
		if (!employee.getTenantId().equals(assignment.getTenantId())
				|| !employee.getEmployeeId().equals(assignment.getEmployeeId())) {
			throw new ServiceException(BaseSystemMessage.parameterIncorrect());
		}
		deactivateAt(assignment, new Date());
		assignmentService.update(assignment);
		return list(employeeOid);
	}

	static void deactivateAt(FmEmployeeOrgAssignment assignment, Date disabledAt) {
		assignment.setStatus("INACTIVE");
		if (FmDeactivationPeriod.canShorten(assignment.getEffectiveFrom(), assignment.getEffectiveTo(), disabledAt)) {
			assignment.setEffectiveTo(disabledAt);
		}
	}

	@Override
	public DefaultResult<List<FmOptionView>> orgUnitOptions(String employeeOid) throws ServiceException {
		FmEmployee employee = requiredEmployee(employeeOid);
		Map<String, Object> params = new HashMap<>();
		params.put("tenantId", employee.getTenantId());
		params.put("status", "ACTIVE");
		List<FmOptionView> values = orgUnitVersionService.selectCurrentTree(params).getValue().stream()
				.map(value -> new FmOptionView(value.getOrgUnitId(),
						value.getUnitCode() + "／" + value.getUnitName()))
				.toList();
		return success(values);
	}

	@Override
	public DefaultResult<List<FmOptionView>> titleOptions(String employeeOid) throws ServiceException {
		FmEmployee employee = requiredEmployee(employeeOid);
		Map<String, Object> params = new HashMap<>();
		params.put("tenantId", employee.getTenantId());
		params.put("status", "ACTIVE");
		List<FmOptionView> values = titleService.selectListByParams(params, "SORT_NO,TITLE_CODE", "ASC").getValue()
				.stream().map(value -> new FmOptionView(value.getTitleId(),
						value.getTitleCode() + "／" + value.getTitleName()))
				.toList();
		return success(values);
	}

	@Override
	public DefaultResult<List<FmOptionView>> managerOptions(String employeeOid) throws ServiceException {
		FmEmployee employee = requiredEmployee(employeeOid);
		Map<String, String> labels = managerLabels(employee.getTenantId());
		List<FmOptionView> values = labels.entrySet().stream()
				.filter(entry -> !entry.getValue().startsWith(employee.getEmployeeNo() + "／"))
				.map(entry -> new FmOptionView(entry.getKey(), entry.getValue()))
				.sorted((left, right) -> left.label().compareTo(right.label()))
				.toList();
		return success(values);
	}

	private void validate(FmEmployeeOrgAssignmentCommand command, FmEmployee employee) throws ServiceException {
		if (StringUtils.isAnyBlank(command.orgUnitId(), command.titleId(), command.managerSource())) {
			throw new ServiceException(BaseSystemMessage.parameterIncorrect());
		}
		if (!MANAGER_SOURCES.contains(command.managerSource())) {
			throw new ServiceException("直屬主管來源不正確");
		}
		if (command.effectiveFrom() == null
				|| command.effectiveTo() != null && !command.effectiveTo().after(command.effectiveFrom())) {
			throw new ServiceException("任職有效期間不正確");
		}
		if ("EXPLICIT".equals(command.managerSource()) != StringUtils.isNotBlank(command.directManagerAssignmentId())) {
			throw new ServiceException("指定直屬主管時必須選擇有效主管任職");
		}
		if (!unitLabels(employee.getTenantId()).containsKey(command.orgUnitId())) {
			throw new ServiceException("部門不存在、已停用或不屬於此 Tenant");
		}
		if (!titleLabels(employee.getTenantId()).containsKey(command.titleId())) {
			throw new ServiceException("職稱不存在、已停用或不屬於此 Tenant");
		}
		if ("Y".equals(StringUtils.defaultIfBlank(command.isPrimary(), "N"))) {
			boolean duplicate = assignments(employee).stream()
					.anyMatch(value -> "Y".equals(value.getIsPrimary()) && "ACTIVE".equals(value.getStatus())
							&& !value.getOid().equals(command.oid())
							&& periodsOverlap(value.getEffectiveFrom(), value.getEffectiveTo(),
									command.effectiveFrom(), command.effectiveTo()));
			if (duplicate) {
				throw new ServiceException("同一員工只能有一筆有效的主要任職");
			}
		}
	}

	private void validateExplicitManager(FmEmployeeOrgAssignmentCommand command, FmEmployee employee,
			String assignmentId) throws ServiceException {
		Map<String, Object> params = new HashMap<>();
		params.put("tenantId", employee.getTenantId());
		params.put("status", "ACTIVE");
		Map<String, FmEmployeeOrgAssignment> byId = assignmentService.selectListByParams(params,
				"EMPLOYEE_ORG_ASSIGNMENT_ID", "ASC").getValue().stream()
				.collect(Collectors.toMap(FmEmployeeOrgAssignment::getEmployeeOrgAssignmentId, Function.identity()));
		FmEmployeeOrgAssignment manager = byId.get(command.directManagerAssignmentId());
		if (manager == null || !effectiveNow(manager)) {
			throw new ServiceException("指定的直屬主管任職不存在或不在有效期間");
		}
		if (employee.getEmployeeId().equals(manager.getEmployeeId())) {
			throw new ServiceException("直屬主管不可指定自己");
		}
		params.put("employeeId", manager.getEmployeeId());
		FmEmployee supervisor = effectiveEmployees(params).get(manager.getEmployeeId());
		if (supervisor == null) {
			throw new ServiceException("指定的主管員工已停用或不在有效期間");
		}
		if ("INACTIVE".equals(command.status())) {
			return;
		}
		Date from = command.effectiveFrom();
		Date to = command.effectiveTo();
		if (!periodsOverlap(manager.getEffectiveFrom(), manager.getEffectiveTo(), from, to)
				|| !periodsOverlap(supervisor.getEffectiveFrom(), supervisor.getEffectiveTo(), from, to)) {
			throw new ServiceException("指定的主管員工或任職與本次任職期間沒有交集");
		}
		validateManagerChain(employee.getEmployeeId(), assignmentId, manager, byId, from, to);
	}

	private void validateManagerChain(String employeeId, String assignmentId, FmEmployeeOrgAssignment manager,
			Map<String, FmEmployeeOrgAssignment> byId, Date from, Date to) throws ServiceException {
		Set<String> visited = new HashSet<>();
		visited.add(employeeId);
		// A cycle requires every link to be in force at the same time.
		while (manager != null) {
			if (manager.getEffectiveFrom() != null && manager.getEffectiveFrom().after(from)) {
				from = manager.getEffectiveFrom();
			}
			if (manager.getEffectiveTo() != null && (to == null || manager.getEffectiveTo().before(to))) {
				to = manager.getEffectiveTo();
			}
			if (to != null && !from.before(to)) {
				return;
			}
			if (!visited.add(manager.getEmployeeId())) {
				throw new ServiceException("指定的直屬主管會形成主管循環，請重新選擇");
			}
			if (!"EXPLICIT".equals(manager.getManagerSource())) {
				return;
			}
			// The edited assignment's proposed period is already in the intersection.
			if (assignmentId.equals(manager.getDirectManagerAssignmentId())) {
				throw new ServiceException("指定的直屬主管會形成主管循環，請重新選擇");
			}
			manager = byId.get(manager.getDirectManagerAssignmentId());
		}
	}

	private List<FmEmployeeOrgAssignment> assignments(FmEmployee employee) throws ServiceException {
		Map<String, Object> params = new HashMap<>();
		params.put("tenantId", employee.getTenantId());
		params.put("employeeId", employee.getEmployeeId());
		return assignmentService.selectListByParams(params, "IS_PRIMARY DESC,EFFECTIVE_FROM", "ASC").getValue();
	}

	private Map<String, String> unitLabels(String tenantId) throws ServiceException {
		Map<String, Object> params = new HashMap<>();
		params.put("tenantId", tenantId);
		params.put("status", "ACTIVE");
		return orgUnitVersionService.selectCurrentTree(params).getValue().stream()
				.collect(Collectors.toMap(FmOrgUnitView::getOrgUnitId,
						value -> value.getUnitCode() + "／" + value.getUnitName()));
	}

	private Map<String, String> titleLabels(String tenantId) throws ServiceException {
		Map<String, Object> params = new HashMap<>();
		params.put("tenantId", tenantId);
		params.put("status", "ACTIVE");
		return titleService.selectListByParams(params, "SORT_NO,TITLE_CODE", "ASC").getValue().stream()
				.collect(Collectors.toMap(FmOrgTitle::getTitleId,
						value -> value.getTitleCode() + "／" + value.getTitleName()));
	}

	private Map<String, String> managerLabels(String tenantId) throws ServiceException {
		Map<String, Object> params = new HashMap<>();
		params.put("tenantId", tenantId);
		params.put("status", "ACTIVE");
		Map<String, FmEmployee> employees = effectiveEmployees(params);
		Map<String, String> units = unitLabels(tenantId);
		List<FmEmployeeOrgAssignment> assignments = assignmentService.selectListByParams(params,
				"EMPLOYEE_ORG_ASSIGNMENT_ID", "ASC").getValue();
		Map<String, String> values = new HashMap<>();
		for (FmEmployeeOrgAssignment assignment : assignments) {
			FmEmployee employee = employees.get(assignment.getEmployeeId());
			if (employee != null && effectiveNow(assignment)) {
				values.put(assignment.getEmployeeOrgAssignmentId(), employee.getEmployeeNo() + "／"
						+ employee.getDisplayName() + "／" + units.getOrDefault(assignment.getOrgUnitId(), ""));
			}
		}
		return values;
	}

	private Map<String, FmEmployee> effectiveEmployees(Map<String, Object> params) throws ServiceException {
		Date now = new Date();
		return employeeService.selectListByParams(params, "EMPLOYEE_NO", "ASC").getValue().stream()
				.filter(value -> value.getEffectiveFrom() == null || !value.getEffectiveFrom().after(now))
				.filter(value -> value.getEffectiveTo() == null || value.getEffectiveTo().after(now))
				.collect(Collectors.toMap(FmEmployee::getEmployeeId, Function.identity()));
	}

	private boolean periodsOverlap(Date leftFrom, Date leftTo, Date rightFrom, Date rightTo) {
		return (leftTo == null || rightFrom == null || rightFrom.before(leftTo))
				&& (rightTo == null || leftFrom == null || leftFrom.before(rightTo));
	}

	private boolean effectiveNow(FmEmployeeOrgAssignment assignment) {
		Date now = new Date();
		return (assignment.getEffectiveFrom() == null
				|| !assignment.getEffectiveFrom().after(now))
				&& (assignment.getEffectiveTo() == null
						|| assignment.getEffectiveTo().after(now));
	}

	private FmEmployee requiredEmployee(String oid) throws ServiceException {
		if (StringUtils.isBlank(oid)) {
			throw new ServiceException(BaseSystemMessage.parameterBlank());
		}
		FmEmployee employee = employeeService.selectByPrimaryKey(oid).getValueEmptyThrowMessage();
		tenantAccessGuard.requireAccess(employee.getTenantId());
		return employee;
	}

	private void apply(FmEmployeeOrgAssignment assignment, FmEmployeeOrgAssignmentCommand command) {
		assignment.setOrgUnitId(command.orgUnitId());
		assignment.setTitleId(command.titleId());
		assignment.setManagerSource(command.managerSource());
		assignment.setDirectManagerAssignmentId("EXPLICIT".equals(command.managerSource())
				? command.directManagerAssignmentId() : null);
		assignment.setIsPrimary(StringUtils.defaultIfBlank(command.isPrimary(), "N"));
		assignment.setStatus(StringUtils.defaultIfBlank(command.status(), "ACTIVE"));
		assignment.setEffectiveFrom(command.effectiveFrom());
		assignment.setEffectiveTo(command.effectiveTo());
	}

	private <T> DefaultResult<T> success(T value) {
		DefaultResult<T> result = new DefaultResult<>();
		result.setSuccess(YesNoKeyProvide.YES);
		result.setValue(value);
		return result;
	}
}

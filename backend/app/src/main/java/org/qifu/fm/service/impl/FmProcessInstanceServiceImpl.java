package org.qifu.fm.service.impl;

import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import org.qifu.base.mapper.IBaseMapper;
import org.qifu.base.service.BaseService;
import org.qifu.fm.entity.FmProcessInstance;
import org.qifu.fm.mapper.FmProcessInstanceMapper;
import org.qifu.fm.model.FmOperationsProcessSummary;
import org.qifu.fm.model.FmOperationsDailySummary;
import org.qifu.fm.model.FmOperationsProcessRanking;
import org.qifu.fm.model.FmOperationsTaskRanking;
import org.qifu.fm.model.FmUserProcessHistoryRow;
import java.util.List;
import org.qifu.fm.service.IFmProcessInstanceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

@Service
@Transactional(readOnly = true)
public class FmProcessInstanceServiceImpl extends BaseService<FmProcessInstance, String>
        implements IFmProcessInstanceService {

    private final FmProcessInstanceMapper mapper;

    public FmProcessInstanceServiceImpl(FmProcessInstanceMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    protected IBaseMapper<FmProcessInstance, String> getBaseMapper() {
        return mapper;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = false)
    public FmProcessInstance lockInstance(String tenantId, String processInstanceId) {
        if (tenantId == null || tenantId.isBlank() || processInstanceId == null || processInstanceId.isBlank()) {
            throw new IllegalArgumentException("PROCESS_IDENTITY_REQUIRED");
        }
        return mapper.lockInstance(Map.of("tenantId", tenantId, "processInstanceId", processInstanceId));
    }

    @Override
    @Transactional(readOnly = false)
    public boolean updateStatus(
            String tenantId,
            String processInstanceId,
            String currentStatus,
            String targetStatus,
            Date endDate,
            String updateAccount) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("tenantId", tenantId);
        parameters.put("processInstanceId", processInstanceId);
        parameters.put("currentStatus", currentStatus);
        parameters.put("targetStatus", targetStatus);
        parameters.put("endDate", endDate);
        parameters.put("uuserid", updateAccount);
        parameters.put("udate", new Date());
        return mapper.updateStatus(parameters) == 1;
    }

    @Override
    public FmOperationsProcessSummary operationsSummary(
            String tenantId, Date startDate, Date endDate) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("tenantId", tenantId);
        parameters.put("startDate", startDate);
        parameters.put("endDate", endDate);
        return mapper.selectOperationsSummary(parameters);
    }

    @Override
    public List<FmOperationsDailySummary> operationsDailySummary(
            String tenantId, Date startDate, Date endDate) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("tenantId", tenantId);
        parameters.put("startDate", startDate);
        parameters.put("endDate", endDate);
        return mapper.selectOperationsDailySummary(parameters);
    }

    @Override
    public List<FmOperationsProcessRanking> operationsProcessRanking(
            String tenantId, Date startDate, Date endDate) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("tenantId", tenantId);
        parameters.put("startDate", startDate);
        parameters.put("endDate", endDate);
        return mapper.selectOperationsProcessRanking(parameters);
    }

    @Override
    public List<FmOperationsTaskRanking> operationsTaskRanking(
            String tenantId, Date startDate, Date endDate) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("tenantId", tenantId);
        parameters.put("startDate", startDate);
        parameters.put("endDate", endDate);
        return mapper.selectOperationsTaskRanking(parameters);
    }

    @Override
    public List<FmUserProcessHistoryRow> userHistory(Map<String, Object> parameters) {
        return mapper.selectUserHistory(parameters);
    }

    @Override
    public List<String> signedFieldPolicies(Map<String, Object> parameters) {
        return mapper.signedFieldPolicies(parameters);
    }

    @Override
    public long countUserHistory(Map<String, Object> parameters) {
        return mapper.countUserHistory(parameters);
    }
}

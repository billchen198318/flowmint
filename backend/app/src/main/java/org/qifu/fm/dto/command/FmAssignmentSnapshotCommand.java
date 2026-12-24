package org.qifu.fm.dto.command;

import java.util.List;
import java.util.Map;

import org.qifu.fm.dto.view.FmResolverCandidateView;

public record FmAssignmentSnapshotCommand(
        String tenantId,
        String formDataId,
        String processInstanceId,
        String taskId,
        String taskDefKey,
        String resolverType,
        String sourceAccount,
        String sourceOrgUnitId,
        String resolutionContext,
        String resultType,
        List<FmResolverCandidateView> candidates,
        Map<String, String> leaveAssignees) {

    public FmAssignmentSnapshotCommand(String tenantId, String formDataId,
            String processInstanceId, String taskId, String taskDefKey, String resolverType,
            String sourceAccount, String sourceOrgUnitId, String resolutionContext,
            String resultType, List<FmResolverCandidateView> candidates) {
        this(tenantId, formDataId, processInstanceId, taskId, taskDefKey, resolverType,
                sourceAccount, sourceOrgUnitId, resolutionContext, resultType, candidates, Map.of());
    }
}

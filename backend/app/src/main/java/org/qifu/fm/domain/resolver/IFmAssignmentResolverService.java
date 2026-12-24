package org.qifu.fm.domain.resolver;

import java.util.Map;

import org.qifu.base.exception.ServiceException;
import org.qifu.fm.dto.view.FmResolverPreviewView;
import org.qifu.fm.entity.FmTaskAssignmentRule;
import org.qifu.fm.entity.FmTaskPolicy;

public interface IFmAssignmentResolverService {

    boolean isActiveEmployee(String tenantId, String account) throws ServiceException;

    FmResolverPreviewView resolve(
            FmTaskAssignmentRule rule,
            String initiatorAccount) throws ServiceException;

    FmResolverPreviewView resolve(
            FmTaskAssignmentRule rule,
            String initiatorAccount,
            Map<String, Object> variables) throws ServiceException;

    static boolean shouldSkipOwnHead(FmTaskAssignmentRule rule, FmTaskPolicy policy) {
        return "INITIATOR_ORG_HEAD".equals(rule.getResolverType())
                && policy != null && "ASSIGNEE".equals(policy.getAssignmentMode())
                && "SKIP_TO_NEXT".equals(policy.getSelfApprovalPolicy());
    }

    FmResolverPreviewView resolve(
            FmTaskAssignmentRule rule, String initiatorAccount,
            Map<String, Object> variables, FmTaskPolicy policy) throws ServiceException;
}

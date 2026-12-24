package org.qifu.fm.flowable;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.YesNoKeyProvide;
import org.qifu.core.entity.TbAccount;
import org.qifu.core.service.IAccountService;
import org.qifu.fm.domain.resolver.IFmAssignmentResolverService;
import org.qifu.fm.entity.FmWorkflowDelegation;
import org.qifu.fm.service.IFmWorkflowDelegationService;
import org.springframework.stereotype.Component;

@Component
public class FmLeaveAssignment {
    private final IFmWorkflowDelegationService delegations;
    private final IFmAssignmentResolverService resolver;
    private final IAccountService<TbAccount, String> accounts;

    public FmLeaveAssignment(IFmWorkflowDelegationService delegations,
            IFmAssignmentResolverService resolver, IAccountService<TbAccount, String> accounts) {
        this.delegations = delegations;
        this.resolver = resolver;
        this.accounts = accounts;
    }

    // Resolve one hop only. Manual DELEGATE grants never confer approval rights.
    FmWorkflowDelegation find(String tenant, String process, String principal,
            Set<String> groups, Date now) throws ServiceException {
        Map<String, Object> params = Map.of("tenantId", tenant,
                "principalAccount", principal, "status", "ACTIVE");
        List<FmWorkflowDelegation> matches = delegations.selectListByParams(params)
                .getValue().stream()
                .filter(d -> tenant.equals(d.getTenantId()) && principal.equals(d.getPrincipalAccount()))
                .filter(d -> applies(d, process, groups, now))
                .toList();
        if (matches.isEmpty()) {
            return null;
        }
        if (matches.size() > 1) {
            throw new ServiceException("同時符合多筆請假代簽授權，請檢查期間及範圍");
        }
        FmWorkflowDelegation grant = matches.getFirst();
        String target = grant.getDelegateAccount();
        if (target == null || target.isBlank() || principal.equals(target)
                || !resolver.isActiveEmployee(tenant, target)) {
            throw new ServiceException("請假代簽人資格無效");
        }
        TbAccount key = new TbAccount();
        key.setAccount(target);
        TbAccount account = accounts.selectByUniqueKey(key).getValue();
        if (account == null || !YesNoKeyProvide.YES.equals(account.getOnJob())) {
            throw new ServiceException("請假代簽帳號未啟用");
        }
        return grant;
    }

    // Flowable creates a separate task per voter. Check sibling grants before assigning.
    void checkParallelTarget(String tenant, String process, String principal, String target,
            Set<String> voters, Map<String, Set<String>> groups, Date now) throws ServiceException {
        Map<String, Object> params = Map.of("tenantId", tenant,
                "delegateAccount", target, "status", "ACTIVE");
        for (FmWorkflowDelegation other : delegations.selectListByParams(params).getValue()) {
            String voter = other.getPrincipalAccount();
            if (!principal.equals(voter) && voters.contains(voter)
                    && applies(other, process, groups.getOrDefault(voter, Set.of()), now)) {
                throw new ServiceException("多位會簽人指向同一請假代簽人");
            }
        }
    }

    static boolean applies(FmWorkflowDelegation grant, String process,
            Set<String> groups, Date now) {
        if (!"ACTIVE".equals(grant.getStatus()) || grant.getEffectiveFrom() == null
                || grant.getEffectiveTo() == null || now.before(grant.getEffectiveFrom())
                || !now.before(grant.getEffectiveTo())) {
            return false;
        }
        return switch (grant.getScopeType()) {
            case "LEAVE_ALL" -> true;
            case "LEAVE_PROCESS" -> process.equals(grant.getScopeRefId());
            case "LEAVE_APPROVAL_GROUP" -> grant.getScopeRefId() != null
                    && groups.contains(grant.getScopeRefId());
            default -> false;
        };
    }
}

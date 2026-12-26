package org.qifu.fm.domain.runtime;

import java.util.Date;
import java.util.List;

import org.qifu.fm.entity.FmProcessStartProxy;
import org.springframework.stereotype.Component;

@Component
public class FmProcessStartProxyEvaluator {

    public boolean isAuthorized(
            String initiatorAccount,
            String ownerAccount,
            String processDefId,
            List<FmProcessStartProxy> proxies,
            Date now) {
        if (initiatorAccount == null || ownerAccount == null) {
            return false;
        }
        if (initiatorAccount.equals(ownerAccount)) {
            return true;
        }
        if (proxies == null || now == null) {
            return false;
        }
        return proxies.stream()
                .filter(value -> "ACTIVE".equals(value.getStatus()))
                .filter(value -> !value.getEffectiveFrom().after(now)
                        && value.getEffectiveTo().after(now))
                .anyMatch(value -> "ALL".equals(value.getScopeType())
                        || "PROCESS".equals(value.getScopeType())
                                && processDefId.equals(value.getScopeRefId()));
    }
}

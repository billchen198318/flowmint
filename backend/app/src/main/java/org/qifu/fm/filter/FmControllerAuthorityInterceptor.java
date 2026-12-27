package org.qifu.fm.filter;

import java.io.IOException;

import org.qifu.base.exception.ServiceException;
import org.qifu.core.interceptor.ControllerAuthorityCheckInterceptor;
import org.qifu.fm.domain.externalapi.FmExternalApiContext;
import org.qifu.fm.domain.externalapi.FmExternalApiEndpointCatalog;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** External requests have an API principal established by the authentication filter. */
public final class FmControllerAuthorityInterceptor extends ControllerAuthorityCheckInterceptor {
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        String path = request.getServletPath();
        String base = FmExternalApiAuthenticationFilter.BASE_PATH;
        if (path == null || !path.startsWith(base)) {
            return super.preHandle(request, response, handler);
        }
        try {
            var principal = FmExternalApiContext.getRequired();
            String scope = FmExternalApiEndpointCatalog.requiredScope(path.substring(base.length()));
            if (scope != null && principal.hasScope(scope)) {
                return true;
            }
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        } catch (ServiceException missingPrincipal) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        }
        return false;
    }
}

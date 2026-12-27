package org.qifu.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.qifu.fm.domain.externalapi.FmExternalApiContext;
import org.qifu.fm.domain.externalapi.FmExternalApiPrincipal;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class FmControllerAuthorityTest {
    private static final String BASE = "/api/fm/external/v1/runtime/requests/";

    @AfterEach
    void clear() {
        FmExternalApiContext.clear();
    }

    @Test
    void submitRequiresAuthenticatedClientAndMatchingScope() throws Exception {
        check(BASE + "submit", 401);
        FmExternalApiContext.set(new FmExternalApiPrincipal("T", "client", "code", "key",
                Set.of("runtime.request.submit"), Set.of("PR"), Set.of("tester"), 10, 100, "127.0.0.1"));
        check(BASE + "submit", 200);
        check(BASE + "status", 403);
        check(BASE + "unknown", 403);
        check("/api/fm/requests/submit", 401);
    }

    private void check(String path, int expected) throws Exception {
        var request = new MockHttpServletRequest("POST", path);
        request.setServletPath(path);
        request.setContentType("application/json");
        var response = new MockHttpServletResponse();
        var interceptor = new WebConfig(null).controllerAuthorityCheckInterceptor();
        assertEquals(expected == 200, interceptor.preHandle(request, response, new Object()));
        assertEquals(expected, response.getStatus());
    }
}

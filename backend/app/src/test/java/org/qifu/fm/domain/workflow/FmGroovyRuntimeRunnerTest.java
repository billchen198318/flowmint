package org.qifu.fm.domain.workflow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;

import java.net.InetSocketAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;

import com.sun.net.httpserver.HttpServer;

class FmGroovyRuntimeRunnerTest {

    @Test
    void timeoutAfterRemoteAcceptanceDoesNotRepeatPost() throws Exception {
        var accepted = new AtomicInteger();
        var release = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/orders", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                accepted.incrementAndGet();
                release.await(15, TimeUnit.SECONDS);
                exchange.sendResponseHeaders(204, -1);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        try (var handlers = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setExecutor(handlers);
            server.start();
            try {
                runTimedOutPost(server.getAddress().getPort());
                assertEquals(1, accepted.get());
            } finally {
                release.countDown();
                server.stop(0);
            }
        }
    }

    private void runTimedOutPost(int port) throws Exception {
        var runner = new FmGroovyRuntimeRunner(true, false, "", "", "", "", "");
        String script = """
                import java.net.URI
                import java.net.http.HttpClient
                import java.net.http.HttpRequest
                import java.net.http.HttpResponse
                import java.time.Duration
                def request = HttpRequest.newBuilder(URI.create('http://127.0.0.1:%d/orders'))
                    .timeout(Duration.ofSeconds(12))
                    .POST(HttpRequest.BodyPublishers.ofString('test-order')).build()
                def response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
                return [total: response.statusCode()]
                """.formatted(port);
        var request = FmGroovyInProcessTestRequest.bytes("RUN", script);
        var error = assertThrows(ServiceException.class,
                () -> runner.execute("T", runner.profile(), request, 5000));
        assertEquals("GROOVY_TIMEOUT", error.getMessage());
    }

    @Test
    void requiresIndependentRuntimeEnablement() {
        var disabled = new FmGroovyRuntimeRunner(false, false, "", "", "", "", "");
        assertEquals("GROOVY_RUNTIME_UNAVAILABLE",
                assertThrows(ServiceException.class, disabled::profile).getMessage());
        var enabled = new FmGroovyRuntimeRunner(true, false, "", "", "", "", "");
        assertEquals("5.0.6", enabled.profile().groovyVersion());
    }

    @Test
    void onlyTrustedAdmissionAndPreLaunchFailureAreClassifiedAsTransient() throws Exception {
        var transport = mock(FmGroovyPreviewRunner.class);
        var profile = new FmGroovyVersionManifest.EngineProfile("5.0.6", "ExampleJDK", "21.0.10+7",
                "local/worker@sha256:" + "a".repeat(64), "1");
        when(transport.profile()).thenReturn(profile);
        var runner = new FmGroovyRuntimeRunner(transport, new FmGroovyPreviewQuota());
        for (String code : new String[] { "GROOVY_SUPERVISOR_START_FAILED", "GROOVY_PREVIEW_RUNNER_FAILED",
                "GROOVY_PREVIEW_CANCELLED", "GROOVY_TIMEOUT", "secret path",
                "ENGINE_PROFILE_DISABLED", "GROOVY_PROFILE_POLICY_UNAVAILABLE" }) {
            doThrow(new ServiceException(code)).when(transport).execute(any(), anyInt());
            String expected = "GROOVY_SUPERVISOR_START_FAILED".equals(code)
                    ? "GROOVY_RUNTIME_START_UNAVAILABLE" : "GROOVY_RUNTIME_RUNNER_FAILED";
            if ("ENGINE_PROFILE_DISABLED".equals(code) || "GROOVY_PROFILE_POLICY_UNAVAILABLE".equals(code)
                    || "GROOVY_TIMEOUT".equals(code)) {
                expected = code;
            }
            assertEquals(expected, assertThrows(ServiceException.class,
                    () -> runner.execute("T", profile, new byte[0], 100)).getMessage());
        }
    }

    @Test
    void busyAdmissionNeverLaunchesSupervisor() throws Exception {
        var transport = mock(FmGroovyPreviewRunner.class);
        var quota = new FmGroovyPreviewQuota();
        var profile = new FmGroovyVersionManifest.EngineProfile("5.0.6", "ExampleJDK", "21.0.10+7",
                "local/worker@sha256:" + "a".repeat(64), "1");
        when(transport.profile()).thenReturn(profile);
        var runner = new FmGroovyRuntimeRunner(transport, quota);
        try (var first = quota.acquire("T"); var second = quota.acquire("T")) {
            assertEquals("GROOVY_RUNTIME_BUSY", assertThrows(ServiceException.class,
                    () -> runner.execute("T", profile, new byte[0], 100)).getMessage());
        }
        org.mockito.Mockito.verify(transport, org.mockito.Mockito.never()).execute(any(), anyInt());
    }
}

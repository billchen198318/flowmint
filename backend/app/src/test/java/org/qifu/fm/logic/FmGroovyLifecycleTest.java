package org.qifu.fm.logic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.qifu.fm.logic.GroovyRuntimeFixture.*;

import org.junit.jupiter.api.Test;
import org.qifu.fm.domain.runtime.FmFormSubmissionValidator;
import org.qifu.fm.domain.workflow.FmGroovyDraftValidator;
import org.qifu.fm.domain.workflow.FmGroovyPreviewProtocol;
import org.qifu.fm.domain.workflow.FmGroovyPreviewQuota;
import org.qifu.fm.domain.workflow.FmGroovyPreviewRunner;
import org.qifu.fm.domain.workflow.FmGroovyPublicationCompiler;
import org.qifu.fm.domain.workflow.FmGroovyRuntimeMapping.TrustedContext;
import org.qifu.fm.domain.workflow.FmGroovyRuntimePreparation;
import org.qifu.fm.domain.workflow.FmGroovyRuntimeRunner;
import org.qifu.fm.domain.workflow.FmGroovyVersionManifest;
import org.qifu.fm.entity.FmProcessVersion;

import tools.jackson.databind.json.JsonMapper;

class FmGroovyLifecycleTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final FmGroovyPreviewRunner preview = new FmGroovyPreviewRunner(true, false, "", "", "", "", "");
    private final FmGroovyRuntimeRunner runtime = new FmGroovyRuntimeRunner(true, false, "", "", "", "", "");

    private record Release(FmProcessVersion version, String script, FmGroovyVersionManifest.Manifest manifest) {}

    private Release compile(int number, String script, double expected) throws Exception {
        var version = version();
        version.setVersionNo(number);
        version.setVersionStatus("DRAFT");
        var commands = bindings(script);
        var binding = commands.getFirst();
        var manifest = FmGroovyVersionManifest.build(version, "P", commands, preview.profile());
        var request = JSON.createObjectNode();
        request.put("protocolVersion", 2).put("profile", FmGroovyDraftValidator.PROFILE)
                .put("operation", "RUN").put("script", script).put("generation", 1)
                .put("invocationId", "preview" + number).put("attemptId", "try" + number)
                .put("bindingSha256", manifest.bindings().getFirst().sha256());
        request.putObject("context").put("mode", "PREVIEW");
        request.putObject("input").put("amount", 12.5);
        request.set("inputSchema", JSON.readTree(binding.inputSchema()));
        request.set("outputSchema", JSON.readTree(binding.outputSchema()));
        var response = preview.execute(JSON.writeValueAsBytes(request), 5000);
        var result = FmGroovyPreviewProtocol.response(response, request, manifest.sha256(), null, 0);
        assertEquals("SUCCEEDED", result.status());
        assertEquals(expected, result.result().path("total").asDouble());
        var verified = new FmGroovyPublicationCompiler(preview, new FmGroovyPreviewQuota())
                .compile(version, "P", commands, FORM);
        assertEquals(manifest, verified.manifest());
        version.setBpmnSha256(manifest.bpmnSha256());
        version.setVersionStatus("PUBLISHED");
        return new Release(version, script, verified.manifest());
    }

    private void checkRuntime(Release release, double expected) throws Exception {
        var version = release.version();
        var manifest = release.manifest();
        var preparation = new FmGroovyRuntimePreparation(version, "P", bindings(release.script()),
                runtime.profile(), manifest.canonicalJson(), manifest.sha256(), "calculate", FORM);
        var context = new TrustedContext("T", "P", version.getVersionNo(), "instance", "calculate",
                "run" + version.getVersionNo(), START, "business", "DOC001", "applicant", "initiator", "ORG");
        var request = preparation.runRequest(preparation.input(FORM_DATA, context, 3), "attempt", 1);
        var response = runtime.execute("T", runtime.profile(), JSON.writeValueAsBytes(request), preparation.timeoutMs());
        var result = FmGroovyPreviewProtocol.response(response, request, manifest.sha256(), null, 0);
        assertEquals("SUCCEEDED", result.status());
        var plan = preparation.apply(FORM_DATA, result.result().toString(), new FmFormSubmissionValidator(JSON));
        assertEquals(expected, JSON.readTree(plan.formJson()).path("total").asDouble());
    }

    @Test
    void retiredAndCurrentScriptsMatchTheirOwnPreview() throws Exception {
        var first = compile(1, "return [total: input.amount * 2G]", 25);
        var second = compile(2, "return [total: input.amount * 3G]", 37.5);
        first.version().setVersionStatus("RETIRED");
        checkRuntime(second, 37.5);
        checkRuntime(first, 25);
        var error = assertThrows(IllegalArgumentException.class, () -> FmGroovyVersionManifest.verify(
                first.version(), "P", bindings(second.script()), runtime.profile(),
                first.manifest().canonicalJson(), first.manifest().sha256()));
        assertEquals("GROOVY_MANIFEST_MISMATCH", error.getMessage());
    }
}

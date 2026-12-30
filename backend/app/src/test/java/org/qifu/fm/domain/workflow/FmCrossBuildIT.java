package org.qifu.fm.domain.workflow;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.flowable.engine.ProcessEngine;
import org.flowable.engine.ProcessEngineConfiguration;
import org.flowable.engine.delegate.JavaDelegate;
import org.junit.jupiter.api.Test;
import org.qifu.fm.domain.attachment.FmAttachmentStorageService;
import org.qifu.fm.domain.runtime.FmFormSubmissionValidator;
import org.qifu.fm.dto.command.FmGroovyBindingCommand;
import org.qifu.fm.entity.FmProcessVersion;
import org.springframework.mock.env.MockEnvironment;

import tools.jackson.databind.json.JsonMapper;

// Two separate Maven invocations. The first JVM closes before the second opens the same H2 file.
class FmCrossBuildIT {
    private static final String DESIGN = """
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                xmlns:fm="https://flowmint.qifu.org/schema/bpmn" targetNamespace="test">
              <process id="P" isExecutable="true">
                <startEvent id="start"/>
                <userTask id="review"/>
                <serviceTask id="calculate" fm:taskType="GROOVY" fm:bindingId="calculation"/>
                <userTask id="legacy"/>
                <endEvent id="end"/>
                <sequenceFlow id="a" sourceRef="start" targetRef="review"/>
                <sequenceFlow id="b" sourceRef="review" targetRef="calculate"/>
                <sequenceFlow id="c" sourceRef="calculate" targetRef="legacy"/>
                <sequenceFlow id="d" sourceRef="legacy" targetRef="end"/>
              </process>
            </definitions>
            """;
    private static final String FORM = """
            {"components":[{"type":"number","key":"amount","validate":{"required":true}},
              {"type":"textfield","key":"legacy"},
              {"type":"number","key":"total","properties":{"flowmintSystemTaskWritable":true}}]}
            """;
    private static final String SCRIPT = "return [total: input.amount * 2G]";
    private static final Date CREATED = Date.from(Instant.parse("2026-12-01T00:00:00Z"));
    private static final byte[] FILE = {12, 34, 56, 78};
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final FmGroovyPreviewRunner runner = new FmGroovyPreviewRunner(
            true, "", "", "", new FmGroovyProfileRevocationPolicy(""));

    private FmProcessVersion version(int n, String xml, String status) {
        var v = new FmProcessVersion();
        v.setTenantId("T");
        v.setProcessDefId("P");
        v.setVersionNo(n);
        v.setVersionStatus(status);
        v.setBpmnXml(xml);
        v.setBpmnSha256(FmGroovyContractJson.sha256(xml));
        return v;
    }

    private Map<String, Object> publish(ProcessEngine engine, int n) throws Exception {
        String field = n == 1 ? "legacy" : "newReview";
        var xml = DESIGN.replace("legacy", field);
        var command = new FmGroovyBindingCommand("calculate", "calculation",
                n == 1 ? SCRIPT : SCRIPT.replace("2G", "3G"),
                """
                {"type":"object","required":["amount"],"properties":{"amount":{"type":"number"}}}
                """,
                """
                {"type":"object","properties":{"total":{"type":"number"}}}
                """,
                """
                {"mappingVersion":1,"input":{"amount":{"source":"FORM_DATA","path":"amount"}},
                 "output":{"total":{"target":"FORM_DATA","path":"total"}}}
                """, 3000);
        var evidence = new FmGroovyPublicationCompiler(runner, new FmGroovyPreviewQuota()).compile(
                version(n, xml, "DRAFT"), "P", List.of(command), FORM.replace("legacy", field));
        var manifest = evidence.manifest();
        engine.getRepositoryService().createDeployment().tenantId("T")
                .addBpmnModel("upgrade.bpmn20.xml", FmGroovyRuntimeBpmn.prepare(xml, evidence)).deploy();
        return Map.of("design", xml, "schema", FORM.replace("legacy", field), "version", n,
                "manifest", manifest.canonicalJson(), "digest", manifest.sha256(),
                "command", JSON.writeValueAsString(command), "data", "{\"amount\":12,\"" + field + "\":\"kept\"}");
    }

    private void calculate(org.flowable.engine.delegate.DelegateExecution execution) throws Exception {
        var vars = execution.getVariables();
        int n = (int) vars.get("version");
        var command = JSON.readValue((String) vars.get("command"), FmGroovyBindingCommand.class);
        var preparation = new FmGroovyRuntimePreparation(
                version(n, (String) vars.get("design"), n == 1 ? "RETIRED" : "PUBLISHED"),
                "P", List.of(command), runner.profile(), (String) vars.get("manifest"), (String) vars.get("digest"),
                "calculate", (String) vars.get("schema"));
        var context = new FmGroovyRuntimeMapping.TrustedContext("T", "P", n, execution.getProcessInstanceId(),
                "calculate", "invocation", CREATED.toInstant(), "business", null, "owner", "owner", null);
        String data = (String) vars.get("data");
        var request = preparation.runRequest(preparation.input(data, context, 1), "attempt", 1);
        String literal = n == 1 ? SCRIPT : SCRIPT.replace("2G", "3G");
        assertEquals(literal, request.path("script").asText());
        var response = JSON.readTree(runner.execute(JSON.writeValueAsBytes(request), command.timeoutMs()));
        assertEquals("SUCCEEDED", response.path("status").asText(), response.toString());
        var plan = preparation.apply(data, response.path("result").toString(), new FmFormSubmissionValidator(JSON));
        execution.setVariable("data", plan.formJson());
    }

    @Test
    void handOff() throws Exception {
        Path dir = Path.of(System.getProperty("upgrade.dir")).toAbsolutePath();
        boolean seed = "seed".equals(System.getProperty("upgrade.phase"));
        assertEquals(!seed, Files.exists(dir.resolve("instance")));
        var storage = new FmAttachmentStorageService(new MockEnvironment().withProperty("base.uploadDir", dir.toString()));
        var config = ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:file:" + dir.resolve("engine").toString().replace('\\', '/') + (seed ? "" : ";IFEXISTS=TRUE"))
                .setDatabaseSchemaUpdate(seed ? "true" : "false").setAsyncExecutorActivate(false);
        var beans = new HashMap<Object, Object>();
        beans.put("fmGroovyTaskDelegate", (JavaDelegate) execution -> {
            try {
                calculate(execution);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        config.setBeans(beans);
        var engine = config.buildProcessEngine();
        try {
            var runtime = engine.getRuntimeService();
            var tasks = engine.getTaskService();
            var jobs = engine.getManagementService();
            if (seed) {
                var vars = new HashMap<>(publish(engine, 1));
                var file = storage.storeTemporary("T", "batch", new ByteArrayInputStream(FILE), FILE.length);
                storage.promote("T", "batch", file.fileOid(), CREATED);
                vars.put("file", file.fileOid());
                var id = runtime.startProcessInstanceByKeyAndTenantId("P", vars, "T").getId();
                var task = tasks.createTaskQuery().processInstanceId(id).singleResult();
                assertEquals("review", task.getTaskDefinitionKey());
                Files.write(dir.resolve("instance"), List.of(id, task.getId(), file.fileOid()));
                System.out.println("T58 seed " + id + " task " + task.getId());
                return;
            }
            var saved = Files.readAllLines(dir.resolve("instance"));
            var old = saved.get(0);
            var fresh = runtime.startProcessInstanceByKeyAndTenantId("P", publish(engine, 2), "T").getId();
            assertEquals(saved.get(2), runtime.getVariable(old, "file"));
            assertArrayEquals(FILE, storage.readFormal("T", saved.get(2), CREATED));
            for (String id : List.of(old, fresh)) {
                boolean legacy = old.equals(id);
                var task = tasks.createTaskQuery().processInstanceId(id).singleResult();
                if (legacy) assertEquals(saved.get(1), task.getId());
                assertEquals("review", task.getTaskDefinitionKey());
                tasks.complete(task.getId());
                jobs.executeJob(jobs.createJobQuery().processInstanceId(id).singleResult().getId());
                var next = tasks.createTaskQuery().processInstanceId(id).singleResult();
                var key = legacy ? "legacy" : "newReview";
                assertEquals(key, next.getTaskDefinitionKey());
                var data = JSON.readTree((String) runtime.getVariable(id, "data"));
                assertEquals("kept", data.path(key).asText());
                assertEquals(legacy ? 24 : 36, data.path("total").asInt());
                System.out.println("T58 resume " + id + " task " + next.getTaskDefinitionKey() + " data " + data);
                tasks.complete(next.getId());
                assertEquals(0, runtime.createProcessInstanceQuery().processInstanceId(id).count());
            }
        } finally {
            engine.close();
        }
    }
}

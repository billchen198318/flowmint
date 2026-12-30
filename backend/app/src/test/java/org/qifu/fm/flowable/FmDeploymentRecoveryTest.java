package org.qifu.fm.flowable;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import org.flowable.engine.ProcessEngine;
import org.flowable.engine.ProcessEngineConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class FmDeploymentRecoveryTest {
    private static final String BPMN = """
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="test">
              <process id="auditRecovery" isExecutable="true">
                <startEvent id="start"/>
                <sequenceFlow id="a" sourceRef="start" targetRef="review"/>
                <userTask id="review"/>
                <sequenceFlow id="b" sourceRef="review" targetRef="legacy"/>
                <userTask id="legacy"/>
                <sequenceFlow id="c" sourceRef="legacy" targetRef="end"/>
                <endEvent id="end"/>
              </process>
            </definitions>
            """;

    private ProcessEngine open(String url) {
        return ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl(url).setJdbcUsername("sa").setJdbcPassword("")
                .setDatabaseSchemaUpdate("true").setAsyncExecutorActivate(false).buildProcessEngine();
    }

    private String url() {
        return "jdbc:h2:mem:" + UUID.randomUUID();
    }

    @Test
    void restoredDeploymentResumesOriginalRouteAfterNewPublication(@TempDir Path dir) throws Exception {
        String source = url();
        String target = url();
        String id;
        String deployment;
        String taskId;
        String form = "{\"legacy\":12,\"attachment\":\"file1\"}";
        Path attachment = Files.writeString(dir.resolve("file1"), "synthetic attachment");
        Path backup = Files.createDirectory(dir.resolve("backup"));
        Path script = backup.resolve("export.sql");
        try (var keep = java.sql.DriverManager.getConnection(source, "sa", "")) {
            var jdbc = new JdbcTemplate(new DriverManagerDataSource(source, "sa", ""));
            var engine = open(source);
            try {
                deployment = engine.getRepositoryService().createDeployment()
                        .addString("audit.bpmn20.xml", BPMN).deploy().getId();
                id = engine.getRuntimeService().startProcessInstanceByKey("auditRecovery",
                        Map.of("tenant", "T", "formVersion", 1, "scriptVersion", 1)).getId();
                taskId = engine.getTaskService().createTaskQuery().processInstanceId(id).singleResult().getId();
                jdbc.execute("CREATE TABLE fm_form_data (PROCESS_INSTANCE_ID VARCHAR PRIMARY KEY, DATA_CONTENT VARCHAR)");
                jdbc.execute("CREATE TABLE fm_form_snapshot (PROCESS_INSTANCE_ID VARCHAR PRIMARY KEY, FORM_VERSION_NO INT, DATA_CONTENT VARCHAR)");
                jdbc.update("INSERT INTO fm_form_data VALUES (?,?)", id, form);
                jdbc.update("INSERT INTO fm_form_snapshot VALUES (?,1,?)", id, form);
            } finally {
                engine.close();
            }
            Files.copy(attachment, backup.resolve("file1"));
            jdbc.execute("SCRIPT TO '" + script.toString().replace("'", "''") + "'");
        }
        var restored = Files.copy(backup.resolve("file1"), dir.resolve("restored-file1"));
        try (var keep = java.sql.DriverManager.getConnection(target, "sa", "")) {
            var jdbc = new JdbcTemplate(new DriverManagerDataSource(target, "sa", ""));
            jdbc.execute("RUNSCRIPT FROM '" + script.toString().replace("'", "''") + "'");
            var engine = open(target);
            try {
                var repository = engine.getRepositoryService();
                var tasks = engine.getTaskService();
                var runtime = engine.getRuntimeService();
                repository.createDeployment().addString("audit.bpmn20.xml", BPMN.replace("legacy", "newReview")).deploy();
                try (var resource = repository.getResourceAsStream(deployment, "audit.bpmn20.xml")) {
                    assertEquals(BPMN, new String(resource.readAllBytes(), StandardCharsets.UTF_8));
                }
                assertEquals(form, jdbc.queryForObject("""
                        SELECT s.DATA_CONTENT FROM fm_form_snapshot s JOIN fm_form_data d
                        ON s.PROCESS_INSTANCE_ID=d.PROCESS_INSTANCE_ID AND s.DATA_CONTENT=d.DATA_CONTENT
                        WHERE s.FORM_VERSION_NO=1 AND s.PROCESS_INSTANCE_ID=?
                        """, String.class, id));
                assertEquals(-1L, Files.mismatch(attachment, restored));
                assertEquals(1, runtime.getVariable(id, "formVersion"));
                assertEquals(1, runtime.getVariable(id, "scriptVersion"));
                assertEquals(taskId, tasks.createTaskQuery().processInstanceId(id).singleResult().getId());
                var next = runtime.startProcessInstanceByKey("auditRecovery").getId();
                for (var process : new String[] {id, next}) {
                    var review = tasks.createTaskQuery().processInstanceId(process).singleResult();
                    assertEquals("review", review.getTaskDefinitionKey());
                    tasks.complete(review.getId());
                    var followUp = tasks.createTaskQuery().processInstanceId(process).singleResult();
                    assertEquals(process.equals(id) ? "legacy" : "newReview", followUp.getTaskDefinitionKey());
                    tasks.complete(followUp.getId());
                    assertEquals(0, runtime.createProcessInstanceQuery().processInstanceId(process).count());
                }
            } finally {
                engine.close();
            }
        }
    }
}

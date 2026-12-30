package org.qifu.fm.domain.workflow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.Date;
import java.util.Map;
import org.flowable.engine.ProcessEngineConfiguration;
import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;
import org.mockito.ArgumentCaptor;
import org.qifu.fm.dto.command.FmProcessSubmitCommand;
import org.qifu.fm.entity.FmEmployeeOrgAssignment;
import org.qifu.fm.entity.FmFormData;
import org.qifu.fm.entity.FmFormSnapshot;
import org.qifu.fm.entity.FmProcessVersion;
import org.qifu.fm.logic.impl.FmProcessRuntimeLogicServiceImpl;
import org.qifu.fm.logic.impl.FmRuntimeAuditLogicServiceImpl;
import org.qifu.fm.service.IFmFormDataService;
import org.qifu.fm.service.IFmFormSnapshotService;
import org.qifu.fm.service.IFmTaskActionService;
import org.qifu.fm.service.IFmTaskAssignmentSnapshotService;
import org.springframework.test.util.ReflectionTestUtils;

import tools.jackson.databind.ObjectMapper;

class FmGatewayRoutingTest {
    private static final String XML = """
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" targetNamespace="FlowMint">
              <process id="QA_GATEWAY" isExecutable="true">
                <startEvent id="start"/>
                <sequenceFlow id="enter" sourceRef="start" targetRef="route"/>
                <exclusiveGateway id="route" default="fallback"/>
                <sequenceFlow id="high" sourceRef="route" targetRef="finance">
                  <conditionExpression xsi:type="tFormalExpression">${flowmintFormData.amount &gt;= 100}</conditionExpression>
                </sequenceFlow>
                <sequenceFlow id="medium" sourceRef="route" targetRef="manager">
                  <conditionExpression xsi:type="tFormalExpression">${flowmintFormData.amount &gt;= 50}</conditionExpression>
                </sequenceFlow>
                <sequenceFlow id="fallback" sourceRef="route" targetRef="review"/>
                <userTask id="finance"/>
                <userTask id="manager"/>
                <userTask id="review"/>
                <sequenceFlow id="a" sourceRef="finance" targetRef="end"/>
                <sequenceFlow id="b" sourceRef="manager" targetRef="end"/>
                <sequenceFlow id="c" sourceRef="review" targetRef="end"/>
                <endEvent id="end"/>
              </process>
            </definitions>
            """;

    @Test
    void missingDefaultIsRejectedBeforeDeployment() {
        var error = assertThrows(ServiceException.class, () -> new FmBpmnDesignValidator()
                .validate(XML.replace(" default=\"fallback\"", ""), "QA_GATEWAY"));
        assertTrue(error.getMessage().contains("Default Flow"));
    }

    @Test
    void firstMatchWinsAndNoMatchTakesDefault() throws Exception {
        new FmBpmnDesignValidator().validate(XML, "QA_GATEWAY");
        var engine = ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:mem:gatewayRouting;DB_CLOSE_DELAY=-1")
                .setDatabaseSchemaUpdate("true").setAsyncExecutorActivate(false).buildProcessEngine();
        try {
            engine.getRepositoryService().createDeployment().addString("route.bpmn20.xml", XML).deploy();
            var runtime = engine.getRuntimeService();
            var tasks = engine.getTaskService();
            for (var sample : Map.of(100, "finance", 50, "manager", 49, "review").entrySet()) {
                var forms = mock(IFmFormDataService.class);
                var snapshots = mock(IFmFormSnapshotService.class);
                var mapper = new ObjectMapper();
                var audit = new FmRuntimeAuditLogicServiceImpl(forms, snapshots,
                        mock(IFmTaskActionService.class), mock(IFmTaskAssignmentSnapshotService.class),
                        null, null, null, null, null);
                var service = new FmProcessRuntimeLogicServiceImpl(
                        null, null, null, null, null, null, null, null, forms, null,
                        null, null, null, null, null, null, null, null, null, null,
                        audit, null, mapper, null, null);
                var command = new FmProcessSubmitCommand("QA", "QA_GATEWAY", "form", 1,
                        "key", "user", Map.of("amount", sample.getKey()), null, 1);
                var version = new FmProcessVersion();
                version.setVersionNo(1);
                var assignment = new FmEmployeeOrgAssignment();
                assignment.setOrgUnitId("org");
                var now = new Date();
                FmFormData data = ReflectionTestUtils.invokeMethod(service, "insertFormData",
                        command, assignment, "business", "doc", now);
                Map<String, Object> variables = ReflectionTestUtils.invokeMethod(service, "runtimeVariables",
                        command, version, assignment, data, "business", "user");
                var instance = runtime.startProcessInstanceByKey("QA_GATEWAY", variables);
                audit.recordSubmit("QA", instance.getId(), data, "user", "user", now);
                var snapshot = ArgumentCaptor.forClass(FmFormSnapshot.class);
                verify(snapshots).insert(snapshot.capture());
                assertEquals(sample.getKey().intValue(), mapper.readTree(
                        snapshot.getValue().getDataContent()).get("amount").asInt());
                assertEquals(command.formData(), runtime.getVariable(instance.getId(), "flowmintFormData"));
                var task = tasks.createTaskQuery().processInstanceId(instance.getId()).singleResult();
                assertEquals(sample.getValue(), task.getTaskDefinitionKey());
                tasks.complete(task.getId());
                assertEquals(0, runtime.createProcessInstanceQuery().processInstanceId(instance.getId()).count());
            }
        } finally {
            engine.close();
        }
    }
}

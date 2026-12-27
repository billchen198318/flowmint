package org.qifu.fm.domain.workflow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.flowable.engine.ProcessEngineConfiguration;
import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;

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
                var instance = runtime.startProcessInstanceByKey("QA_GATEWAY",
                        Map.of("flowmintFormData", Map.of("amount", sample.getKey())));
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

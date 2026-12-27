package org.qifu.fm.domain.workflow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.flowable.engine.ProcessEngine;
import org.flowable.engine.ProcessEngineConfiguration;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;

class FmParallelGatewayTest {
    private static ProcessEngine engine;
    private String id;

    @BeforeAll
    static void deploy() throws Exception {
        String xml = """
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="FlowMint">
                  <process id="QA_PARALLEL" isExecutable="true">
                    <startEvent id="start"/>
                    <userTask id="correction"/>
                    <parallelGateway id="split"/>
                    <userTask id="finance"/>
                    <userTask id="manager"/>
                    <parallelGateway id="join"/>
                    <userTask id="finalReview"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="a" sourceRef="start" targetRef="correction"/>
                    <sequenceFlow id="b" sourceRef="correction" targetRef="split"/>
                    <sequenceFlow id="c" sourceRef="split" targetRef="finance"/>
                    <sequenceFlow id="d" sourceRef="split" targetRef="manager"/>
                    <sequenceFlow id="e" sourceRef="finance" targetRef="join"/>
                    <sequenceFlow id="f" sourceRef="manager" targetRef="join"/>
                    <sequenceFlow id="g" sourceRef="join" targetRef="finalReview"/>
                    <sequenceFlow id="h" sourceRef="finalReview" targetRef="end"/>
                  </process>
                </definitions>
                """;
        new FmBpmnDesignValidator().validate(xml, "QA_PARALLEL");
        engine = ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:mem:parallelGateway;DB_CLOSE_DELAY=-1")
                .setDatabaseSchemaUpdate("true").setAsyncExecutorActivate(false).buildProcessEngine();
        engine.getRepositoryService().createDeployment().addString("parallel.bpmn20.xml", xml).deploy();
    }

    @AfterAll
    static void close() {
        if (engine != null) engine.close();
    }

    @BeforeEach
    void start() {
        id = engine.getRuntimeService().startProcessInstanceByKey("QA_PARALLEL").getId();
        complete("correction");
        assertEquals(List.of("finance", "manager"), active());
    }

    private List<String> active() {
        return engine.getTaskService().createTaskQuery().processInstanceId(id).list().stream()
                .map(Task::getTaskDefinitionKey).sorted().toList();
    }

    private void complete(String key) {
        var tasks = engine.getTaskService();
        tasks.complete(tasks.createTaskQuery().processInstanceId(id).taskDefinitionKey(key).singleResult().getId());
    }

    private void assertEnded() {
        assertEquals(List.of(), active());
        assertEquals(0, engine.getRuntimeService().createExecutionQuery().processInstanceId(id).count());
    }

    @Test
    void waitsForBothThenCreatesOneReview() {
        complete("finance");
        assertEquals(List.of("manager"), active());
        complete("manager");
        assertEquals(List.of("finalReview"), active());
        complete("finalReview");
        assertEnded();
    }

    @Test
    void rejectCancelsBothBranches() {
        engine.getRuntimeService().deleteProcessInstance(id, "REJECT");
        assertEnded();
    }

    @Test
    void rejectCancelsWaitingJoin() {
        complete("manager");
        engine.getRuntimeService().deleteProcessInstance(id, "REJECT");
        assertEnded();
    }

    private void returnFinance() throws Exception {
        var tasks = engine.getTaskService();
        var finance = tasks.createTaskQuery().processInstanceId(id).taskDefinitionKey("finance").singleResult();
        FmCorrectionTransition.move(engine.getRuntimeService(), engine.getRepositoryService(),
                tasks, finance, "correction", task -> false);
    }

    private void verifyCorrectionRound() throws Exception {
        returnFinance();
        assertEquals(List.of("correction"), active());
        complete("correction");
        assertEquals(List.of("finance", "manager"), active());
        complete("finance");
        assertEquals(List.of("manager"), active());
        complete("manager");
        assertEquals(List.of("finalReview"), active());
        complete("finalReview");
        assertEnded();
    }

    @Test
    void returnCancelsPendingSibling() throws Exception {
        verifyCorrectionRound();
    }

    @Test
    void returnClearsPreviousJoinArrival() throws Exception {
        complete("manager");
        verifyCorrectionRound();
    }

    @Test
    void repeatedCorrectionsStillProduceOnlyOneReview() throws Exception {
        returnFinance();
        complete("correction");
        complete("manager");
        verifyCorrectionRound();
    }

    @Test
    void pendingAddSignOrDownstreamTargetLeavesBothTasksIntact() {
        var tasks = engine.getTaskService();
        var finance = tasks.createTaskQuery().processInstanceId(id).taskDefinitionKey("finance").singleResult();
        assertThrows(ServiceException.class, () -> FmCorrectionTransition.move(engine.getRuntimeService(),
                engine.getRepositoryService(), tasks, finance, "correction",
                task -> "manager".equals(task.getTaskDefinitionKey())));
        assertThrows(ServiceException.class, () -> FmCorrectionTransition.move(engine.getRuntimeService(),
                engine.getRepositoryService(), tasks, finance, "finalReview", task -> false));
        assertEquals(List.of("finance", "manager"), active());
    }

    @Test
    void pendingDelegationKeepsBothTasks() {
        var tasks = engine.getTaskService();
        var manager = tasks.createTaskQuery().processInstanceId(id).taskDefinitionKey("manager").singleResult();
        tasks.delegateTask(manager.getId(), "delegate");
        assertThrows(ServiceException.class, this::returnFinance);
        assertEquals(List.of("finance", "manager"), active());
    }
}

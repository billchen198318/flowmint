package org.qifu.fm.flowable;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.flowable.engine.ProcessEngineConfiguration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.qifu.base.model.DefaultResult;
import org.qifu.fm.domain.runtime.FmFormSubmissionValidator;
import org.qifu.fm.dto.view.FmDataActionExecutionView;
import org.qifu.fm.entity.FmFormData;
import org.qifu.fm.entity.FmFormSnapshot;
import org.qifu.fm.entity.FmFormVersion;
import org.qifu.fm.logic.IFmDataActionLogicService;
import org.qifu.fm.service.IFmFormDataService;
import org.qifu.fm.service.IFmFormSnapshotService;
import org.qifu.fm.service.IFmFormVersionService;

import tools.jackson.databind.ObjectMapper;

class FmDataActionGatewayEngineTest {
    private static final String BPMN = """
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                xmlns:flowable="http://flowable.org/bpmn"
                xmlns:fm="https://flowmint.qifu.org/schema/bpmn" targetNamespace="FlowMint">
              <process id="T48" isExecutable="true">
                <startEvent id="start"/>
                <sequenceFlow id="enter" sourceRef="start" targetRef="price"/>
                <serviceTask id="price" flowable:async="true"
                    flowable:delegateExpression="${fmDataActionTaskDelegate}"
                    fm:taskType="DATA_ACTION" fm:actionCode="PRICE" fm:actionVersion="2"
                    fm:requestMapping='{"original":"FORM_DATA.amount"}'
                    fm:responseMapping='{"total":"FORM_DATA.amount"}'/>
                <sequenceFlow id="priced" sourceRef="price" targetRef="route"/>
                <exclusiveGateway id="route" default="fallback"/>
                <sequenceFlow id="high" sourceRef="route" targetRef="finance">
                  <conditionExpression xsi:type="tFormalExpression">${flowmintFormData.amount &gt;= 100}</conditionExpression>
                </sequenceFlow>
                <sequenceFlow id="fallback" sourceRef="route" targetRef="manager"/>
                <userTask id="finance"/>
                <userTask id="manager"/>
                <sequenceFlow id="a" sourceRef="finance" targetRef="end"/>
                <sequenceFlow id="b" sourceRef="manager" targetRef="end"/>
                <endEvent id="end"/>
              </process>
            </definitions>
            """;

    @ParameterizedTest
    @CsvSource({"99,100,finance", "100,99,manager"})
    void routesOnceUsingAppliedRevision(int before, int after, String expected) throws Exception {
        var actions = mock(IFmDataActionLogicService.class);
        var forms = mock(IFmFormDataService.class);
        var snapshots = mock(IFmFormSnapshotService.class);
        var versions = mock(IFmFormVersionService.class);
        var json = new ObjectMapper();
        var original = Map.of("amount", before, "memo", "keep");
        var updated = Map.of("amount", after, "memo", "keep");
        when(actions.execute("T48", "PRICE", 2, Map.of("original", before), "tester"))
                .thenReturn(result(new FmDataActionExecutionView("EX", "PRICE", 2, false, Map.of("total", after))));
        var version = new FmFormVersion();
        version.setSchemaContent("""
                {"components":[{"type":"number","key":"amount"},{"type":"textfield","key":"memo"}]}
                """);
        when(versions.selectListByParams(any())).thenReturn(result(List.of(version)));
        var current = new FmFormData();
        current.setFormId("F");
        current.setFormVersionNo(1);
        current.setRevisionNo(3);
        current.setLockVersion(4);
        current.setDataContent(json.writeValueAsString(original));
        var saved = new FmFormData();
        saved.setFormVersionNo(1);
        when(forms.selectListByParams(any(), eq("FORM_DATA_ID"), eq("ASC")))
                .thenReturn(result(List.of(current))).thenReturn(result(List.of(saved)));
        when(forms.updateDataContent(eq("T48"), eq("FD"), any(), eq(4))).thenAnswer(call -> {
            saved.setDataContent(call.getArgument(2));
            saved.setRevisionNo(4);
            saved.setLockVersion(5);
            return 1;
        });
        when(snapshots.insertSystemTaskSnapshot(any())).thenReturn("SN");
        var beans = new HashMap<Object, Object>();
        beans.put("fmDataActionTaskDelegate", new FmDataActionTaskDelegate(actions, forms, snapshots,
                versions, new FmFormSubmissionValidator(json), json));
        var config = ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1")
                .setDatabaseSchemaUpdate("true").setAsyncExecutorActivate(false);
        config.setBeans(beans);
        var engine = config.buildProcessEngine();
        try {
            engine.getRepositoryService().createDeployment().addString("t48.bpmn20.xml", BPMN).deploy();
            var runtime = engine.getRuntimeService();
            var jobs = engine.getManagementService();
            var tasks = engine.getTaskService();
            var key = FmTaskAssignmentListener.VARIABLE_FORM_DATA;
            var id = runtime.startProcessInstanceByKey("T48", Map.of(
                    FmTaskAssignmentListener.VARIABLE_TENANT_ID, "T48",
                    FmTaskAssignmentListener.VARIABLE_INITIATOR_ACCOUNT, "tester",
                    FmTaskAssignmentListener.VARIABLE_FORM_DATA_ID, "FD", key, original)).getId();
            assertEquals(original, runtime.getVariable(id, key));
            assertEquals(0, tasks.createTaskQuery().processInstanceId(id).count());
            verifyNoInteractions(actions, snapshots);
            var job = jobs.createJobQuery().processInstanceId(id).singleResult();
            jobs.executeJob(job.getId());

            verify(actions).execute("T48", "PRICE", 2, Map.of("original", before), "tester");
            var capture = ArgumentCaptor.forClass(FmFormSnapshot.class);
            verify(snapshots).insertSystemTaskSnapshot(capture.capture());
            var snapshot = capture.getValue();
            assertEquals(id, snapshot.getProcessInstanceId());
            assertEquals("SYSTEM_TASK_APPLY", snapshot.getActionType());
            assertEquals(4, snapshot.getRevisionNo());
            assertEquals(saved.getDataContent(), snapshot.getDataContent());
            assertEquals(updated, json.readValue(snapshot.getDataContent(), Map.class));
            assertEquals(updated, runtime.getVariable(id, key));
            assertEquals(0, jobs.createJobQuery().processInstanceId(id).count());
            var open = tasks.createTaskQuery().processInstanceId(id).list();
            assertEquals(List.of(expected), open.stream().map(task -> task.getTaskDefinitionKey()).toList());
            tasks.complete(open.getFirst().getId());
            assertEquals(0, runtime.createProcessInstanceQuery().processInstanceId(id).count());
        } finally {
            engine.close();
        }
    }

    private static <T> DefaultResult<T> result(T value) {
        var result = new DefaultResult<T>();
        result.setValue(value);
        return result;
    }
}

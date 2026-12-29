package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.flowable.engine.ProcessEngineConfiguration;
import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.model.User;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.domain.incident.FmAssignmentIncidentRecorder;
import org.qifu.fm.domain.notification.FmNotificationPublisher;
import org.qifu.fm.domain.tenant.FmTenantStatusGuard;
import org.qifu.fm.entity.FmFormData;
import org.qifu.fm.entity.FmProcessInstance;
import org.qifu.fm.entity.FmTenantAccount;
import org.qifu.fm.logic.IFmGroovyCancellationLogicService;
import org.qifu.fm.logic.IFmRuntimeAuditLogicService;
import org.qifu.fm.service.IFmFormDataService;
import org.qifu.fm.service.IFmProcessInstanceService;
import org.qifu.fm.service.IFmTenantAccountService;

class FmRequestProxyCancellationTest {

    private static <T> DefaultResult<List<T>> row(T value) {
        var result = new DefaultResult<List<T>>();
        result.setValue(List.of(value));
        return result;
    }

    @Test
    void onlyActualStarterCanCancelAndOnlyOnce() throws Exception {
        var engine = ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:mem:fm-proxy-cancel;DB_CLOSE_DELAY=-1")
                .setDatabaseSchemaUpdate("true").setAsyncExecutorActivate(false).buildProcessEngine();
        try (var users = mockStatic(UserUtils.class)) {
            engine.getRepositoryService().createDeployment().addString("proxy.bpmn20.xml", """
                    <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="test">
                      <process id="proxy" isExecutable="true">
                        <startEvent id="start"/>
                        <userTask id="review" name="Review"/>
                        <endEvent id="end"/>
                        <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                        <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                      </process>
                    </definitions>
                    """).deploy();
            var runtime = engine.getRuntimeService();
            String id = runtime.startProcessInstanceByKey("proxy").getId();
            var process = new FmProcessInstance();
            process.setInitiatorAccount("starter");
            process.setFormDataId("F");
            process.setInstanceStatus("RUNNING");
            var form = new FmFormData();
            form.setFormDataId("F");
            form.setOwnerAccount("owner");
            form.setDataStatus("SUBMITTED");
            var processes = mock(IFmProcessInstanceService.class);
            var forms = mock(IFmFormDataService.class);
            var accounts = mock(IFmTenantAccountService.class);
            when(accounts.selectListByParams(anyMap())).thenReturn(row(new FmTenantAccount()));
            when(processes.selectListByParams(anyMap())).thenReturn(row(process));
            when(forms.selectListByParams(anyMap())).thenReturn(row(form));
            when(processes.updateStatus(eq("T"), eq(id), eq("RUNNING"), eq("CANCELLED"),
                    any(), eq("starter"))).thenAnswer(call -> {
                        process.setInstanceStatus("CANCELLED");
                        return true;
                    });
            var audit = mock(IFmRuntimeAuditLogicService.class);
            var notices = mock(FmNotificationPublisher.class);
            var parallel = mock(FmParallelAddSignLifecycleService.class);
            var groovy = mock(IFmGroovyCancellationLogicService.class);
            var incidents = mock(FmAssignmentIncidentRecorder.class);
            var logic = new FmRequestTrackingLogicServiceImpl(engine.getTaskService(), runtime,
                    engine.getHistoryService(), accounts, mock(FmTenantStatusGuard.class), processes,
                    null, null, forms, null, null, null, null, null, audit, notices, parallel,
                    null, null, groovy, incidents);
            var user = mock(User.class);
            users.when(UserUtils::getCurrentUser).thenReturn(user);
            for (String account : List.of("owner", "other")) {
                when(user.getUsername()).thenReturn(account);
                assertThrows(ServiceException.class, () -> logic.cancel("T", id, "cancel"));
            }
            when(user.getUsername()).thenReturn("starter");
            assertThrows(ServiceException.class, () -> logic.withdraw("T", id, "withdraw"));
            assertThrows(ServiceException.class, () -> logic.cancel("T", id, "  "));
            assertThrows(ServiceException.class, () -> logic.cancel("T", id, "x".repeat(1001)));
            assertEquals(1, engine.getTaskService().createTaskQuery().processInstanceId(id).count());
            assertEquals("SUBMITTED", form.getDataStatus());
            verifyNoInteractions(audit, notices, parallel, groovy, incidents);

            var result = logic.cancel("T", id, "  cancel  ").getValue();
            assertEquals("CANCEL", result.actionType());
            assertEquals("CANCELLED", result.instanceStatus());
            assertEquals("CANCELLED", form.getDataStatus());
            assertEquals(0, runtime.createProcessInstanceQuery().processInstanceId(id).count());
            assertEquals(0, engine.getTaskService().createTaskQuery().processInstanceId(id).count());
            assertThrows(ServiceException.class, () -> logic.cancel("T", id, "again"));
            verify(forms).update(form);
            verify(audit).recordTaskAction(eq("T"), eq(id), isNull(), isNull(), eq("CANCEL"),
                    eq("CANCELLED"), eq("starter"), eq("owner"), isNull(), eq("cancel"),
                    eq(form), isNull(), any());
            verify(parallel).cancelWaitingForProcess("T", id, "PROCESS_CANCEL");
            verify(groovy).cancelForProcess("T", id);
            verify(incidents).ignoreOpenForProcess(eq("T"), eq(id), eq("starter"),
                    eq("PROCESS_CANCEL: cancel"), any());
            verify(notices).processStatusChanged(eq("T"), eq(id), eq("CANCELLED"),
                    eq(List.of("owner", "starter")), eq("starter"), any());
            verifyNoMoreInteractions(audit, notices, parallel, groovy, incidents);
        } finally {
            engine.close();
        }
    }
}

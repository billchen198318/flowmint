package org.qifu.fm.flowable;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.BaseUserInfo;
import org.qifu.base.util.UserLocalUtils;
import org.qifu.fm.domain.notification.FmNotificationPublisher;
import org.qifu.fm.entity.FmFormData;
import org.qifu.fm.entity.FmProcessInstance;
import org.qifu.fm.service.IFmFormDataService;
import org.qifu.fm.service.IFmProcessInstanceService;

class FmProcessCompletionServiceTest {
    private final IFmProcessInstanceService processes = mock(IFmProcessInstanceService.class);
    private final IFmFormDataService forms = mock(IFmFormDataService.class);
    private final FmNotificationPublisher publisher = mock(FmNotificationPublisher.class);
    private final FmProcessCompletionService service = new FmProcessCompletionService(processes, forms, publisher);
    private final Date now = new Date();

    private void runningProcess() {
        var process = new FmProcessInstance();
        process.setFormDataId("F");
        process.setInitiatorAccount("starter");
        when(processes.updateStatus("T", "P", "RUNNING", "COMPLETED", now, "flowable-process-end"))
                .thenReturn(true, false);
        when(processes.lockInstance("T", "P")).thenReturn(process);
    }

    @Test
    void completesOnceAndNotifiesOwnerAndProxyWithoutOverwritingSystemTaskOutput() {
        runningProcess();
        var form = new FmFormData();
        form.setOid("row");
        form.setOwnerAccount("owner");
        form.setRevisionNo(2);
        form.setDataContent("{}");
        when(forms.lockStateByFormDataId("T", "F")).thenReturn(form);
        service.complete("T", "P", now);
        service.complete("T", "P", now);
        verify(forms).update(argThat(row -> "row".equals(row.getOid())
                && "COMPLETED".equals(row.getDataStatus()) && row.getDataContent() == null
                && row.getRevisionNo() == null && row.getLockVersion() == null));
        verify(publisher).processStatusChanged("T", "P", "COMPLETED",
                List.of("owner", "starter"), "flowable-process-end", now);
    }

    @Test
    void clearsJobActorEvenWhenMailEnqueueFails() {
        runningProcess();
        var form = new FmFormData();
        form.setOwnerAccount("owner");
        when(forms.lockStateByFormDataId("T", "F")).thenReturn(form);
        doAnswer(call -> {
            assertEquals("flowable-process-end", UserLocalUtils.getUserInfo().getUserId());
            throw new ServiceException("mail failed");
        }).when(publisher).processStatusChanged("T", "P", "COMPLETED",
                List.of("owner", "starter"), "flowable-process-end", now);
        assertThrows(ServiceException.class, () -> service.complete("T", "P", now));
        assertNull(UserLocalUtils.getUserInfo());
    }

    @Test
    void preservesExistingJobActor() {
        runningProcess();
        var form = new FmFormData();
        form.setOwnerAccount("owner");
        when(forms.lockStateByFormDataId("T", "F")).thenReturn(form);
        var actor = new BaseUserInfo();
        UserLocalUtils.setUserInfo(actor);
        try {
            service.complete("T", "P", now);
            assertSame(actor, UserLocalUtils.getUserInfo());
        } finally {
            UserLocalUtils.remove();
        }
    }

    @Test
    void missingFormFailsCompletionBeforeNotification() {
        runningProcess();
        assertThrows(ServiceException.class, () -> service.complete("T", "P", now));
        verifyNoInteractions(publisher);
    }

    @Test
    void noTransitionHasNoSideEffects() {
        service.complete("T", "P", now);
        verifyNoInteractions(forms, publisher);
    }
}

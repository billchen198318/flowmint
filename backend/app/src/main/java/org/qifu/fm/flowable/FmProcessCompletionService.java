package org.qifu.fm.flowable;

import java.util.Date;
import java.util.List;

import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.BaseUserInfo;
import org.qifu.base.util.UserLocalUtils;
import org.qifu.fm.domain.notification.FmNotificationPublisher;
import org.qifu.fm.entity.FmFormData;
import org.qifu.fm.service.IFmFormDataService;
import org.qifu.fm.service.IFmProcessInstanceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FmProcessCompletionService {
    private static final String ACTOR = "flowable-process-end";
    private final IFmProcessInstanceService processes;
    private final IFmFormDataService forms;
    private final FmNotificationPublisher notifications;

    public FmProcessCompletionService(IFmProcessInstanceService processes,
            IFmFormDataService forms, FmNotificationPublisher notifications) {
        this.processes = processes;
        this.forms = forms;
        this.notifications = notifications;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void complete(String tenantId, String processId, Date now) {
        // Only the transaction that changes RUNNING to COMPLETED owns the side effects.
        // A process that ends during start has no row yet and is handled by submit.
        if (!processes.updateStatus(tenantId, processId, "RUNNING", "COMPLETED", now, ACTOR)) {
            return;
        }
        var process = processes.lockInstance(tenantId, processId);
        var form = forms.lockStateByFormDataId(tenantId, process.getFormDataId());
        if (form == null) {
            throw new ServiceException("流程結案時找不到表單資料");
        }
        // Keep any content and revision written by the final system task.
        var update = new FmFormData();
        update.setOid(form.getOid());
        update.setDataStatus("COMPLETED");
        update.setUuserid(ACTOR);
        update.setUdate(now);
        // BaseService derives audit fields (including mail CUSERID) from the job context.
        boolean needsJobActor = UserLocalUtils.getUserInfo() == null;
        if (needsJobActor) {
            var actor = new BaseUserInfo();
            actor.setUserId(ACTOR);
            UserLocalUtils.setUserInfo(actor);
        }
        try {
            forms.update(update);
            notifications.processStatusChanged(tenantId, processId, "COMPLETED",
                    List.of(form.getOwnerAccount(), process.getInitiatorAccount()), ACTOR, now);
        } finally {
            if (needsJobActor) {
                UserLocalUtils.remove();
            }
        }
    }
}

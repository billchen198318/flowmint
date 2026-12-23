package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import java.util.List;

import org.flowable.engine.TaskService;
import org.flowable.task.api.TaskQuery;
import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;
import org.qifu.core.model.User;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.dto.command.FmParallelAddSignCancelRequest;
import org.qifu.fm.entity.FmTaskParallelAddSign;
import org.qifu.fm.service.IFmTaskParallelAddSignService;

class FmParallelAddSignCancelServiceTest {
    private final TaskService tasks = mock(TaskService.class);
    private final IFmTaskParallelAddSignService batches = mock(IFmTaskParallelAddSignService.class);
    private final FmParallelAddSignCancelService service =
            new FmParallelAddSignCancelService(tasks, batches, null, null, null, null, null);

    private FmTaskParallelAddSign waiting(int count) {
        var batch = new FmTaskParallelAddSign();
        batch.setOid("batch");
        batch.setParentTaskId("task");
        batch.setInitiatorAccount("owner");
        batch.setStatus("WAITING");
        batch.setCompletedCount(count);
        return batch;
    }

    private void reject(String actor, FmTaskParallelAddSign locked) {
        when(batches.findWaitingByParentTask("tenant", "task")).thenReturn(waiting(0));
        when(batches.lockByOid("tenant", "batch")).thenReturn(locked);
        try (var users = mockStatic(UserUtils.class)) {
            users.when(UserUtils::getCurrentUser).thenReturn(new User(actor, "", "Y", List.of()));
            assertThrows(ServiceException.class, () -> service.cancel("tenant",
                    new FmParallelAddSignCancelRequest("task", "cancel")));
        }
    }

    @Test
    void rejectsReplyCommittedWhileWaitingForLock() {
        reject("owner", waiting(1));
        verifyNoInteractions(tasks);
    }

    @Test
    void anotherCandidateCannotCancel() {
        reject("other", waiting(0));
        verifyNoInteractions(tasks);
    }

    @Test
    void initiatorMustStillBeCandidateOrAssignee() {
        TaskQuery query = mock(TaskQuery.class, RETURNS_SELF);
        when(tasks.createTaskQuery()).thenReturn(query);
        reject("owner", waiting(0));
        verify(query).taskId("task");
        verify(query).taskCandidateOrAssigned("owner");
        verify(query).singleResult();
    }
}

package org.qifu.fm.flowable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.flowable.task.service.delegate.DelegateTask;
import org.junit.jupiter.api.Test;
import org.qifu.base.model.BaseUserInfo;
import org.qifu.base.util.UserLocalUtils;

class FmTaskAssignmentAuditTest {
    @Test
    void jobActorIsScopedToAssignmentAndExistingActorsArePreserved() {
        var listener = new FmTaskAssignmentListener(null, null, null, null, null, null, null, null, null);
        var task = mock(DelegateTask.class);
        when(task.getVariable(anyString())).thenAnswer(call -> {
            throw new IllegalStateException(UserLocalUtils.getUserInfo().getUserId());
        });
        assertNull(UserLocalUtils.getUserInfo());
        try {
            var failure = assertThrows(IllegalStateException.class, () -> listener.notify(task));
            assertEquals("SYSTEM_TASK", failure.getMessage());
            assertNull(UserLocalUtils.getUserInfo());
            var existing = new BaseUserInfo();
            existing.setUserId("external");
            UserLocalUtils.setUserInfo(existing);
            failure = assertThrows(IllegalStateException.class, () -> listener.notify(task));
            assertEquals("external", failure.getMessage());
            assertSame(existing, UserLocalUtils.getUserInfo());
        } finally {
            UserLocalUtils.remove();
        }
    }
}

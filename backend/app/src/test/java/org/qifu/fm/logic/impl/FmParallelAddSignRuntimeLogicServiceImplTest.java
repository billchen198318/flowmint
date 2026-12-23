package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.List;

import org.flowable.engine.TaskService;
import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.core.model.User;
import org.qifu.core.util.UserUtils;
import org.qifu.fm.entity.FmTaskParallelAddSign;
import org.qifu.fm.entity.FmTenantAccount;
import org.qifu.fm.service.IFmEmployeeService;
import org.qifu.fm.service.IFmTaskParallelAddSignMemberService;
import org.qifu.fm.service.IFmTaskParallelAddSignService;
import org.qifu.fm.service.IFmTaskPolicyService;
import org.qifu.fm.service.IFmTenantAccountService;

class FmParallelAddSignRuntimeLogicServiceImplTest {

    @Test
    void transferredTaskOmitsClosedBatchWithoutGrantingDetailAccess() throws Exception {
        var batches = mock(IFmTaskParallelAddSignService.class);
        var members = mock(IFmTaskParallelAddSignMemberService.class);
        var accounts = mock(IFmTenantAccountService.class);
        var active = new DefaultResult<List<FmTenantAccount>>();
        active.setValue(List.of(new FmTenantAccount()));
        when(accounts.selectListByParams(anyMap())).thenReturn(active);
        var logic = new FmParallelAddSignRuntimeLogicServiceImpl(
                mock(TaskService.class), mock(IFmEmployeeService.class), accounts,
                mock(org.qifu.fm.domain.tenant.FmTenantStatusGuard.class),
                mock(IFmTaskPolicyService.class), batches, members,
                mock(FmParallelAddSignStartService.class), mock(FmParallelAddSignCompleteService.class),
                mock(FmParallelAddSignCancelService.class));
        var latest = batch("batch", "COMPLETED", 2, 2);
        latest.setTenantId("tenant");
        latest.setParentTaskId("task");
        latest.setInitiatorAccount("original");
        when(batches.findLatestByParentTask("tenant", "task")).thenReturn(latest);
        try (var users = mockStatic(UserUtils.class)) {
            users.when(UserUtils::getCurrentUser).thenReturn(new User("receiver", "", "Y", List.of()));
            for (String status : List.of("COMPLETED", "CANCELLED")) {
                latest.setStatus(status);
                assertNull(logic.detailForTask("tenant", "task"));
                assertThrows(ServiceException.class, () -> logic.detail("tenant", "task"));
            }
            latest.setStatus("WAITING");
            assertThrows(ServiceException.class, () -> logic.detailForTask("tenant", "task"));
            users.when(UserUtils::getCurrentUser).thenReturn(new User("original", "", "Y", List.of()));
            assertEquals("WAITING", logic.detailForTask("tenant", "task").status());
        }
    }

    @Test
    void returnsCompletedAndCancelledBatchesForProcessTracking() throws Exception {
        IFmTaskParallelAddSignService batches =
                mock(IFmTaskParallelAddSignService.class);
        IFmTaskParallelAddSignMemberService members =
                mock(IFmTaskParallelAddSignMemberService.class);
        FmTaskParallelAddSign completed = batch("completed", "COMPLETED", 2, 2);
        FmTaskParallelAddSign cancelled = batch("cancelled", "CANCELLED", 3, 0);
        when(batches.findByProcessInstance("tenant", "process"))
                .thenReturn(List.of(completed, cancelled));
        when(members.findByBatch("tenant", "completed")).thenReturn(List.of());
        when(members.findByBatch("tenant", "cancelled")).thenReturn(List.of());
        FmParallelAddSignRuntimeLogicServiceImpl logic =
                new FmParallelAddSignRuntimeLogicServiceImpl(
                        mock(TaskService.class), mock(IFmEmployeeService.class),
                        mock(IFmTenantAccountService.class),
                        mock(org.qifu.fm.domain.tenant.FmTenantStatusGuard.class),
                        mock(IFmTaskPolicyService.class),
                        batches, members, mock(FmParallelAddSignStartService.class),
                        mock(FmParallelAddSignCompleteService.class),
                        mock(FmParallelAddSignCancelService.class));

        var result = logic.processDetails("tenant", "process").getValue();

        assertEquals(2, result.size());
        assertEquals("COMPLETED", result.get(0).status());
        assertEquals("CANCELLED", result.get(1).status());
    }

    private FmTaskParallelAddSign batch(
            String oid, String status, int total, int completed) {
        FmTaskParallelAddSign value = new FmTaskParallelAddSign();
        value.setOid(oid);
        value.setStatus(status);
        value.setTotalCount(total);
        value.setCompletedCount(completed);
        value.setAgreeCount(completed);
        value.setDisagreeCount(0);
        return value;
    }
}

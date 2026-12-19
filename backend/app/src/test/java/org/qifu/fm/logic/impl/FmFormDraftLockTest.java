package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;
import org.qifu.fm.domain.tenant.FmTenantAccessGuard;
import org.qifu.fm.dto.command.FmFormVersionCommand;
import org.qifu.fm.entity.FmFormVersion;
import org.qifu.fm.mapper.FmFormVersionMapper;

class FmFormDraftLockTest {

    @Test
    void publishedVersionReadAfterLockCannotBeEditedAsDraft() {
        FmFormVersionMapper mapper = mock(FmFormVersionMapper.class);
        FmFormVersion version = new FmFormVersion();
        version.setTenantId("tenant");
        version.setVersionStatus("PUBLISHED");
        when(mapper.selectForUpdate("version-oid")).thenReturn(version);
        FmFormDefLogicServiceImpl logic = new FmFormDefLogicServiceImpl(
                null, null, mapper, null, null, null, null, null, null, null,
                mock(FmTenantAccessGuard.class));

        var error = assertThrows(ServiceException.class, () -> logic.publish("version-oid", "hash"));
        assertEquals("已發布或已退役版本不可修改", error.getMessage());
    }

    @Test
    void staleContentCannotOverwriteOrPublishAnotherEditorsDraft() throws Exception {
        var mapper = mock(FmFormVersionMapper.class);
        var version = new FmFormVersion();
        version.setTenantId("tenant");
        version.setVersionStatus("DRAFT");
        version.setContentSha256("b".repeat(64));
        when(mapper.selectForUpdate("version-oid")).thenReturn(version);
        var logic = new FmFormDefLogicServiceImpl(
                null, null, mapper, null, null, null, null, null, null, null,
                mock(FmTenantAccessGuard.class));
        for (String hash : new String[] {null, "a".repeat(64)}) {
            var command = new FmFormVersionCommand("version-oid", hash, "{}", "{}", "");
            var save = assertThrows(ServiceException.class, () -> logic.saveDraft(command));
            var publish = assertThrows(ServiceException.class, () -> logic.publish("version-oid", hash));
            assertEquals("表單草稿已被修改，請重新載入後再操作", save.getMessage());
            assertEquals(save.getMessage(), publish.getMessage());
        }
    }
}

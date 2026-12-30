package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.fm.entity.FmFormVersion;
import org.qifu.fm.service.IFmFormVersionService;
import org.springframework.test.util.ReflectionTestUtils;

class FmAttachmentUploadVersionTest {
    @Test
    void pinnedVersionRemainsUsableAfterNewPublication() throws Exception {
        var versions = mock(IFmFormVersionService.class);
        var logic = new FmAttachmentUploadLogicServiceImpl(
                null, null, versions, null, null, null, null, null);
        var result = new DefaultResult<List<FmFormVersion>>();
        var version = new FmFormVersion();
        result.setValue(List.of(version));
        when(versions.selectListByParams(Map.<String, Object>of(
                "tenantId", "A01", "formId", "QA", "versionNo", 1))).thenReturn(result);
        for (String status : List.of("DRAFT", "PUBLISHED", "RETIRED")) {
            version.setVersionStatus(status);
            ReflectionTestUtils.invokeMethod(logic, "validateFormVersion", "A01", "QA", 1);
        }
        version.setVersionStatus("UNKNOWN");
        assertThrows(ServiceException.class, () ->
                ReflectionTestUtils.invokeMethod(logic, "validateFormVersion", "A01", "QA", 1));
        result.setValue(List.of());
        assertThrows(ServiceException.class, () ->
                ReflectionTestUtils.invokeMethod(logic, "validateFormVersion", "A01", "QA", 1));
    }
}

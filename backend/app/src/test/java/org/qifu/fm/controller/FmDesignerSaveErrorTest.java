package org.qifu.fm.controller;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.qifu.base.exception.ServiceException;

class FmDesignerSaveErrorTest {
    @Test
    void nestedSqlFailuresHideDetailsAndBusinessMessagesSurvive() {
        for (int code : new int[] {1020, 1205, 1213, 9999}) {
            var failure = new RuntimeException(new SQLException("fm_process_version", "HY000", code));
            var message = FmDesignerSaveError.forClient(failure).getMessage();
            assertFalse(message.contains("fm_process_version"));
            if (code != 9999) assertTrue(message.contains("重新載入"));
        }
        var business = new ServiceException("表單草稿已被修改");
        assertSame(business, FmDesignerSaveError.forClient(business));
    }
}

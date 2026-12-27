package org.qifu.fm.controller;

import java.sql.SQLException;

import org.qifu.base.exception.ServiceException;

final class FmDesignerSaveError {
    private FmDesignerSaveError() {}

    static Exception forClient(Exception failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                return switch (sql.getErrorCode()) {
                    case 1020, 1205, 1213 -> new ServiceException("資料已被修改或正在儲存，請重新載入後再操作");
                    default -> new ServiceException("儲存失敗，請稍後再試或聯絡系統管理員");
                };
            }
        }
        return failure;
    }
}

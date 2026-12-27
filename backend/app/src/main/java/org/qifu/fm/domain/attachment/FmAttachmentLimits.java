package org.qifu.fm.domain.attachment;

import java.util.Locale;

import org.apache.commons.lang3.StringUtils;
import org.qifu.base.exception.ServiceException;
import tools.jackson.databind.JsonNode;

public record FmAttachmentLimits(long fileBytes, int count, long totalBytes) {
    public static final int MAX_COUNT = 20;
    public static final long MAX_BYTES = 50L * 1024 * 1024;

    public static FmAttachmentLimits from(JsonNode component) throws ServiceException {
        long single = bytes(component.path("fileMaxSize").asString(""));
        boolean multiple = component.path("multiple").asBoolean(false);
        int count = component.path("maxNumberOfFiles").asInt(multiple ? 10 : 1);
        if (!multiple) count = Math.min(count, 1);
        if (count < 1 || count > MAX_COUNT) {
            throw new ServiceException("附件數量設定必須介於 1 至 20");
        }
        if (single < 1 || single > MAX_BYTES) {
            throw new ServiceException("附件單檔上限必須大於零且不可超過 50MB");
        }
        long total = bytes(component.path("flowmintMaxTotalSize").asString(
                Long.toString(Math.min(single * count, MAX_BYTES))));
        if (total < single || total > MAX_BYTES) {
            throw new ServiceException("附件總容量上限不得小於單檔上限且不可超過 50MB");
        }
        return new FmAttachmentLimits(single, count, total);
    }

    public void validate(int files, long size) throws ServiceException {
        if (files > count) throw new ServiceException("附件數量已達此欄位設定上限");
        if (size > totalBytes) throw new ServiceException("附件總容量超過此欄位設定上限");
    }

    private static long bytes(String value) throws ServiceException {
        if (StringUtils.isBlank(value)) return 8L * 1024 * 1024;
        String text = value.trim().toUpperCase(Locale.ROOT).replace(" ", "");
        long unit = text.endsWith("MB") ? 1024 * 1024 : text.endsWith("KB") ? 1024 : 1;
        try {
            return Math.multiplyExact(Long.parseLong(unit == 1 ? text : text.substring(0, text.length() - 2)), unit);
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw new ServiceException("附件大小設定格式錯誤，請使用 KB 或 MB");
        }
    }
}

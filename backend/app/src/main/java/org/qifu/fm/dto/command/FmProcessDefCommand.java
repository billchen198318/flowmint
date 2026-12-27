package org.qifu.fm.dto.command;

public record FmProcessDefCommand(
        String oid,
        String tenantId,
        String processKey,
        String processName,
        String category,
        Integer processSortOrder,
        String description,
        ExpectedMaster expectedMaster) {

    public record ExpectedMaster(String processName, String category, Integer processSortOrder, String description) {}
}

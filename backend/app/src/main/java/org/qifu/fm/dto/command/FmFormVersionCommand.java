package org.qifu.fm.dto.command;

public record FmFormVersionCommand(
        String oid,
        String expectedContentSha256,
        String schemaContent,
        String uiSchemaContent,
        String customScriptContent,
        FmFormDefCommand master) {
}

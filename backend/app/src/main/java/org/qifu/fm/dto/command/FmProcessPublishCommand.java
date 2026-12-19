package org.qifu.fm.dto.command;

import java.util.Map;

public record FmProcessPublishCommand(
        String oid,
        Integer expectedLockVersion,
        String initiatorAccount,
        Map<String, Object> formData) {
}

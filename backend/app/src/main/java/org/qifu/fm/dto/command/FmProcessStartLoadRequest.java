package org.qifu.fm.dto.command;

import com.fasterxml.jackson.annotation.JsonAlias;

public record FmProcessStartLoadRequest(
		String processDefId,
		@JsonAlias("applicantAccount") String ownerAccount) {
}

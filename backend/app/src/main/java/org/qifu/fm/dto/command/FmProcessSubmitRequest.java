package org.qifu.fm.dto.command;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAlias;

public record FmProcessSubmitRequest(
		String processDefId,
		String formId,
		Integer formVersionNo,
		@JsonAlias("applicantAccount") String ownerAccount,
		Map<String, Object> formData,
		String uploadSessionId,
		Integer processVersionNo) {
}

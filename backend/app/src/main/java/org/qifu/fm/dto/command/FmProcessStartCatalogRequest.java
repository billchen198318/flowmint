package org.qifu.fm.dto.command;

import com.fasterxml.jackson.annotation.JsonAlias;

public record FmProcessStartCatalogRequest(
        @JsonAlias("applicantAccount") String ownerAccount) {
}

package org.qifu.fm.dto.view;

import java.util.List;

public record FmResolverPreviewView(
        String taskDefKey,
        Integer ruleSeq,
        String resolverType,
        String resultStatus,
        String message,
        List<FmResolverCandidateView> candidates,
        @com.fasterxml.jackson.annotation.JsonIgnore boolean authorityChainComplete) {

    public FmResolverPreviewView(String taskDefKey, Integer ruleSeq, String resolverType,
            String resultStatus, String message, List<FmResolverCandidateView> candidates) {
        this(taskDefKey, ruleSeq, resolverType, resultStatus, message, candidates, false);
    }
}

package com.example.dataplatform.rag.domain.internal;

import java.util.Objects;

public record RagEvaluationTargetMatch(
        RagEvaluationTarget target,
        Integer rank,
        String matchedChunkId
) {
    public RagEvaluationTargetMatch {
        Objects.requireNonNull(target, "target must not be null");
        if ((rank == null) != (matchedChunkId == null)) {
            throw new IllegalArgumentException(
                    "rank and matchedChunkId must both be present or absent");
        }
        if (rank != null && (rank <= 0 || matchedChunkId.isBlank())) {
            throw new IllegalArgumentException("Target match is invalid");
        }
    }
}

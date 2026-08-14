package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagRetrievalRoute;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

public record RagEvaluationRouteCaseResult(
        RagRetrievalRoute route,
        List<String> rankedChunkIds,
        List<RagEvaluationTargetMatch> targetMatches
) {
    public RagEvaluationRouteCaseResult {
        Objects.requireNonNull(route, "route must not be null");
        rankedChunkIds = rankedChunkIds == null ? List.of() : List.copyOf(rankedChunkIds);
        targetMatches = targetMatches == null ? List.of() : List.copyOf(targetMatches);
        if (rankedChunkIds.stream().anyMatch(id -> id == null || id.isBlank())
                || new HashSet<>(rankedChunkIds).size() != rankedChunkIds.size()
                || targetMatches.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Route evaluation result is invalid");
        }
        for (RagEvaluationTargetMatch match : targetMatches) {
            if (match.rank() != null
                    && (match.rank() > rankedChunkIds.size()
                    || !rankedChunkIds.get(match.rank() - 1).equals(match.matchedChunkId()))) {
                throw new IllegalArgumentException(
                        "Target match rank must reference the ranked chunk list");
            }
        }
    }
}

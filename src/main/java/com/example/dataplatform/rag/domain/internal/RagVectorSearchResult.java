package com.example.dataplatform.rag.domain.internal;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

public record RagVectorSearchResult(
        String indexVersionId,
        RagTextSearchRequest request,
        RagEmbeddingModel queryModel,
        long queryPromptTokenCount,
        Duration queryEmbeddingDuration,
        List<RagTextSearchHit> hits,
        Duration duration
) {
    public RagVectorSearchResult {
        if (indexVersionId == null || indexVersionId.isBlank()) {
            throw new IllegalArgumentException("indexVersionId must not be blank");
        }
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(queryModel, "queryModel must not be null");
        if (queryPromptTokenCount < 0) {
            throw new IllegalArgumentException("queryPromptTokenCount must not be negative");
        }
        Objects.requireNonNull(queryEmbeddingDuration,
                "queryEmbeddingDuration must not be null");
        Objects.requireNonNull(duration, "duration must not be null");
        hits = hits == null ? List.of() : List.copyOf(hits);
        if (queryEmbeddingDuration.isNegative() || duration.isNegative()
                || hits.size() > request.topK()
                || hits.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Vector search result statistics are invalid");
        }
        float previousScore = Float.POSITIVE_INFINITY;
        for (int index = 0; index < hits.size(); index++) {
            RagTextSearchHit hit = hits.get(index);
            if (hit.rank() != index + 1 || hit.score() > previousScore) {
                throw new IllegalArgumentException(
                        "Vector search hits must have continuous ranks and descending scores");
            }
            previousScore = hit.score();
        }
    }
}

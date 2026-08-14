package com.example.dataplatform.rag.domain.internal;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

public record RagHybridSearchResult(
        String indexVersionId,
        RagTextSearchRequest request,
        RagHybridSearchOptions options,
        RagEmbeddingModel queryModel,
        long queryPromptTokenCount,
        Duration queryEmbeddingDuration,
        int bm25CandidateCount,
        Duration bm25Duration,
        int vectorCandidateCount,
        Duration vectorDuration,
        List<RagHybridSearchHit> hits,
        Duration duration
) {
    public RagHybridSearchResult {
        if (indexVersionId == null || indexVersionId.isBlank()) {
            throw new IllegalArgumentException("indexVersionId must not be blank");
        }
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(options, "options must not be null");
        Objects.requireNonNull(queryModel, "queryModel must not be null");
        Objects.requireNonNull(queryEmbeddingDuration,
                "queryEmbeddingDuration must not be null");
        Objects.requireNonNull(bm25Duration, "bm25Duration must not be null");
        Objects.requireNonNull(vectorDuration, "vectorDuration must not be null");
        Objects.requireNonNull(duration, "duration must not be null");
        hits = hits == null ? List.of() : List.copyOf(hits);
        if (queryPromptTokenCount < 0
                || bm25CandidateCount < 0
                || bm25CandidateCount > options.bm25CandidateTopK()
                || vectorCandidateCount < 0
                || vectorCandidateCount > options.vectorCandidateTopK()
                || queryEmbeddingDuration.isNegative()
                || bm25Duration.isNegative()
                || vectorDuration.isNegative()
                || duration.isNegative()
                || options.bm25CandidateTopK() < request.topK()
                || options.vectorCandidateTopK() < request.topK()
                || hits.size() > request.topK()
                || hits.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Hybrid search result statistics are invalid");
        }
        double previousScore = Double.POSITIVE_INFINITY;
        for (int index = 0; index < hits.size(); index++) {
            RagHybridSearchHit hit = hits.get(index);
            if (hit.rank() != index + 1 || hit.rrfScore() > previousScore
                    || (hit.bm25Rank() != null
                        && hit.bm25Rank() > bm25CandidateCount)
                    || (hit.vectorRank() != null
                        && hit.vectorRank() > vectorCandidateCount)) {
                throw new IllegalArgumentException(
                        "Hybrid hits must have continuous ranks and descending RRF scores");
            }
            previousScore = hit.rrfScore();
        }
    }
}

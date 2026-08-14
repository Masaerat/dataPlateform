package com.example.dataplatform.rag.domain.internal;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

public record RagTextSearchResult(
        String indexVersionId,
        RagTextSearchRequest request,
        List<RagTextSearchHit> hits,
        Duration duration
) {
    public RagTextSearchResult {
        if (indexVersionId == null || indexVersionId.isBlank()) {
            throw new IllegalArgumentException("indexVersionId must not be blank");
        }
        Objects.requireNonNull(request, "request must not be null");
        hits = hits == null ? List.of() : List.copyOf(hits);
        Objects.requireNonNull(duration, "duration must not be null");
        if (duration.isNegative() || hits.size() > request.topK()
                || hits.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Search result statistics are invalid");
        }
        float previousScore = Float.POSITIVE_INFINITY;
        for (int index = 0; index < hits.size(); index++) {
            RagTextSearchHit hit = hits.get(index);
            if (hit.rank() != index + 1 || hit.score() > previousScore) {
                throw new IllegalArgumentException(
                        "Search hits must have continuous ranks and descending scores");
            }
            previousScore = hit.score();
        }
    }
}

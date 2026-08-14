package com.example.dataplatform.rag.domain.internal;

import java.util.List;
import java.util.Objects;

public record RagTextSearchHit(
        int rank,
        float score,
        String chunkId,
        String documentId,
        int chunkIndex,
        String sectionId,
        int sectionIndex,
        List<String> headingPath,
        int startOffset,
        int endOffset,
        int tokenCount,
        String rawMarkdown,
        String contentHash,
        RagIndexedSource primarySource,
        List<RagIndexedSource> sources
) {
    public RagTextSearchHit {
        if (rank <= 0 || !Float.isFinite(score) || score < 0.0f) {
            throw new IllegalArgumentException("Search hit rank and score are invalid");
        }
        requireText(chunkId, "chunkId");
        requireText(documentId, "documentId");
        requireText(sectionId, "sectionId");
        requireText(contentHash, "contentHash");
        if (chunkIndex < 0 || sectionIndex < 0 || startOffset < 0
                || endOffset < startOffset || tokenCount <= 0) {
            throw new IllegalArgumentException("Search hit location is invalid");
        }
        headingPath = headingPath == null ? List.of() : List.copyOf(headingPath);
        if (headingPath.stream().anyMatch(Objects::isNull)) {
            throw new NullPointerException("headingPath must not contain null elements");
        }
        Objects.requireNonNull(rawMarkdown, "rawMarkdown must not be null");
        Objects.requireNonNull(primarySource, "primarySource must not be null");
        sources = sources == null ? List.of() : List.copyOf(sources);
        if (sources.isEmpty() || sources.stream().anyMatch(Objects::isNull)
                || !sources.contains(primarySource)) {
            throw new IllegalArgumentException(
                    "sources must contain the non-null primary source");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}

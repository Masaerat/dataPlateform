package com.example.dataplatform.rag.domain.internal;

import java.util.List;
import java.util.Objects;

public record RagCanonicalDocument(
        String documentId,
        String normalizedMarkdown,
        String contentHash,
        RagDocumentSource primarySource,
        List<RagDocumentSource> sources
) {
    public RagCanonicalDocument {
        Objects.requireNonNull(documentId, "documentId must not be null");
        Objects.requireNonNull(normalizedMarkdown, "normalizedMarkdown must not be null");
        Objects.requireNonNull(contentHash, "contentHash must not be null");
        Objects.requireNonNull(primarySource, "primarySource must not be null");
        sources = sources == null ? List.of() : List.copyOf(sources);
        if (sources.isEmpty()) {
            throw new IllegalArgumentException("sources must not be empty");
        }
        if (!sources.contains(primarySource)) {
            throw new IllegalArgumentException("primarySource must be included in sources");
        }
    }
}

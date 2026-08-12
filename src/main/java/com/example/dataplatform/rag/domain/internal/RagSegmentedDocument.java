package com.example.dataplatform.rag.domain.internal;

import java.util.List;
import java.util.Objects;

public record RagSegmentedDocument(
        RagCanonicalDocument canonicalDocument,
        List<RagMarkdownSection> sections
) {
    public RagSegmentedDocument {
        Objects.requireNonNull(canonicalDocument, "canonicalDocument must not be null");
        sections = sections == null ? List.of() : List.copyOf(sections);
        if (sections.isEmpty()) {
            throw new IllegalArgumentException("sections must not be empty");
        }
        if (sections.stream().anyMatch(Objects::isNull)) {
            throw new NullPointerException("sections must not contain null elements");
        }
    }
}

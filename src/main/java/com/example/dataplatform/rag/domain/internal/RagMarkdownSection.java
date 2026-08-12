package com.example.dataplatform.rag.domain.internal;

import java.util.List;
import java.util.Objects;

public record RagMarkdownSection(
        String sectionId,
        String documentId,
        int sectionIndex,
        List<String> headingPath,
        int startOffset,
        int endOffset,
        String rawMarkdown,
        List<RagMarkdownBlock> blocks
) {
    public RagMarkdownSection {
        Objects.requireNonNull(sectionId, "sectionId must not be null");
        Objects.requireNonNull(documentId, "documentId must not be null");
        headingPath = headingPath == null ? List.of() : List.copyOf(headingPath);
        if (headingPath.stream().anyMatch(Objects::isNull)) {
            throw new NullPointerException("headingPath must not contain null elements");
        }
        Objects.requireNonNull(rawMarkdown, "rawMarkdown must not be null");
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
        if (blocks.stream().anyMatch(Objects::isNull)) {
            throw new NullPointerException("blocks must not contain null elements");
        }
        if (sectionIndex < 0) {
            throw new IllegalArgumentException("sectionIndex must not be negative");
        }
        if (startOffset < 0 || endOffset < startOffset) {
            throw new IllegalArgumentException("Section offsets are invalid");
        }
        if (rawMarkdown.length() != endOffset - startOffset) {
            throw new IllegalArgumentException("rawMarkdown length must match section offsets");
        }
    }
}

package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagMarkdownBlockType;

import java.util.List;
import java.util.Objects;

public record RagOversizedBlock(
        String documentId,
        String sectionId,
        int sectionIndex,
        String blockId,
        RagMarkdownBlockType blockType,
        List<String> headingPath,
        int startOffset,
        int endOffset,
        String rawMarkdown,
        int requiredTokens,
        int maxTokens
) {
    public RagOversizedBlock {
        Objects.requireNonNull(documentId, "documentId must not be null");
        Objects.requireNonNull(sectionId, "sectionId must not be null");
        Objects.requireNonNull(blockId, "blockId must not be null");
        Objects.requireNonNull(blockType, "blockType must not be null");
        headingPath = headingPath == null ? List.of() : List.copyOf(headingPath);
        Objects.requireNonNull(rawMarkdown, "rawMarkdown must not be null");
        if (headingPath.stream().anyMatch(Objects::isNull)) {
            throw new NullPointerException("headingPath must not contain null elements");
        }
        if (sectionIndex < 0 || startOffset < 0 || endOffset <= startOffset) {
            throw new IllegalArgumentException("Oversized block location is invalid");
        }
        if (rawMarkdown.isBlank()) {
            throw new IllegalArgumentException("rawMarkdown must not be blank");
        }
        if (maxTokens <= 0 || requiredTokens <= maxTokens) {
            throw new IllegalArgumentException("Oversized block token counts are invalid");
        }
    }
}

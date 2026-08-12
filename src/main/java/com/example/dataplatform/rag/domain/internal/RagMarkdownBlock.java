package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagMarkdownBlockType;

import java.util.Objects;

public record RagMarkdownBlock(
        String blockId,
        int blockIndex,
        RagMarkdownBlockType type,
        int startOffset,
        int endOffset,
        String rawMarkdown
) {
    public RagMarkdownBlock {
        Objects.requireNonNull(blockId, "blockId must not be null");
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(rawMarkdown, "rawMarkdown must not be null");
        if (blockIndex < 0) {
            throw new IllegalArgumentException("blockIndex must not be negative");
        }
        if (startOffset < 0 || endOffset < startOffset) {
            throw new IllegalArgumentException("Block offsets are invalid");
        }
        if (rawMarkdown.length() != endOffset - startOffset) {
            throw new IllegalArgumentException("rawMarkdown length must match block offsets");
        }
    }
}

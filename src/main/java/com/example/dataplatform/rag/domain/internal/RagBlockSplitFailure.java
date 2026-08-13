package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagBlockSplitFailureReason;
import com.example.dataplatform.rag.domain.enums.RagBlockSplitStrategy;
import com.example.dataplatform.rag.domain.enums.RagMarkdownBlockType;

import java.util.Objects;

public record RagBlockSplitFailure(
        String documentId,
        String sectionId,
        String blockId,
        RagMarkdownBlockType blockType,
        RagBlockSplitStrategy attemptedStrategy,
        RagBlockSplitFailureReason reason,
        int requiredTokens,
        int maxTokens,
        String detail
) {
    public RagBlockSplitFailure {
        Objects.requireNonNull(documentId, "documentId must not be null");
        Objects.requireNonNull(sectionId, "sectionId must not be null");
        Objects.requireNonNull(blockId, "blockId must not be null");
        Objects.requireNonNull(blockType, "blockType must not be null");
        Objects.requireNonNull(attemptedStrategy, "attemptedStrategy must not be null");
        Objects.requireNonNull(reason, "reason must not be null");
        Objects.requireNonNull(detail, "detail must not be null");
        if (requiredTokens <= maxTokens || maxTokens <= 0 || detail.isBlank()) {
            throw new IllegalArgumentException("Split failure details are invalid");
        }
    }
}

package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.common.exception.ErrorCode;

import java.util.List;
import java.util.Objects;

public record RagEmbeddingBatchFailure(
        int batchIndex,
        int startInputIndex,
        List<String> chunkIds,
        ErrorCode errorCode,
        String message
) {
    public RagEmbeddingBatchFailure {
        chunkIds = chunkIds == null ? List.of() : List.copyOf(chunkIds);
        Objects.requireNonNull(errorCode, "errorCode must not be null");
        if (batchIndex < 0 || startInputIndex < 0 || chunkIds.isEmpty()) {
            throw new IllegalArgumentException("Embedding batch failure location is invalid");
        }
        if (chunkIds.stream().anyMatch(chunkId -> chunkId == null || chunkId.isBlank())) {
            throw new IllegalArgumentException("chunkIds must contain only non-blank values");
        }
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("message must not be blank");
        }
    }
}

package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;

import java.util.Objects;

public record RagTokenCount(
        String modelName,
        RagEmbeddingInputType inputType,
        int tokenCount,
        int maxContextTokens
) {
    public RagTokenCount {
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalArgumentException("modelName must not be blank");
        }
        Objects.requireNonNull(inputType, "inputType must not be null");
        if (tokenCount <= 0) {
            throw new IllegalArgumentException("tokenCount must be positive");
        }
        if (maxContextTokens <= 0) {
            throw new IllegalArgumentException("maxContextTokens must be positive");
        }
    }

    public boolean exceedsContext() {
        return tokenCount > maxContextTokens;
    }
}

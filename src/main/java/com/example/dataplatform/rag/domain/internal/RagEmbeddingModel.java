package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;

import java.util.Objects;

public record RagEmbeddingModel(
        RagEmbeddingProviderType provider,
        String modelName,
        int dimensions
) {
    public RagEmbeddingModel {
        Objects.requireNonNull(provider, "provider must not be null");
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalArgumentException("modelName must not be blank");
        }
        if (dimensions <= 0) {
            throw new IllegalArgumentException("dimensions must be positive");
        }
    }
}

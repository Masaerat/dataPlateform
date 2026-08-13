package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

public record RagEmbeddingResult(
        RagEmbeddingModel model,
        RagEmbeddingInputType inputType,
        List<RagEmbeddingVector> vectors,
        int inputCount,
        long promptTokenCount,
        Duration duration
) {
    public RagEmbeddingResult {
        Objects.requireNonNull(model, "model must not be null");
        Objects.requireNonNull(inputType, "inputType must not be null");
        vectors = vectors == null ? List.of() : List.copyOf(vectors);
        if (vectors.stream().anyMatch(Objects::isNull)) {
            throw new NullPointerException("vectors must not contain null elements");
        }
        if (inputCount <= 0 || vectors.size() != inputCount) {
            throw new IllegalArgumentException("inputCount must match non-empty vectors");
        }
        for (int index = 0; index < vectors.size(); index++) {
            RagEmbeddingVector vector = vectors.get(index);
            if (vector.inputIndex() != index) {
                throw new IllegalArgumentException("vector inputIndex must match result order");
            }
            if (vector.values().length != model.dimensions()) {
                throw new IllegalArgumentException("vector dimensions must match model dimensions");
            }
        }
        if (promptTokenCount < 0) {
            throw new IllegalArgumentException("promptTokenCount must not be negative");
        }
        Objects.requireNonNull(duration, "duration must not be null");
        if (duration.isNegative()) {
            throw new IllegalArgumentException("duration must not be negative");
        }
    }
}

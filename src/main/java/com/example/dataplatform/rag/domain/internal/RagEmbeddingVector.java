package com.example.dataplatform.rag.domain.internal;

import java.util.Arrays;

public record RagEmbeddingVector(int inputIndex, float[] values) {
    public RagEmbeddingVector {
        if (inputIndex < 0) {
            throw new IllegalArgumentException("inputIndex must not be negative");
        }
        if (values == null || values.length == 0) {
            throw new IllegalArgumentException("values must not be empty");
        }
        values = values.clone();
        for (float value : values) {
            if (!Float.isFinite(value)) {
                throw new IllegalArgumentException("values must contain only finite numbers");
            }
        }
    }

    @Override
    public float[] values() {
        return values.clone();
    }

    @Override
    public boolean equals(Object candidate) {
        return this == candidate
                || candidate instanceof RagEmbeddingVector other
                && inputIndex == other.inputIndex
                && Arrays.equals(values, other.values);
    }

    @Override
    public int hashCode() {
        return 31 * Integer.hashCode(inputIndex) + Arrays.hashCode(values);
    }
}

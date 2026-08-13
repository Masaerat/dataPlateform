package com.example.dataplatform.rag.domain.internal;

import java.util.Arrays;

public record RagChunkEmbedding(
        String chunkId,
        int inputIndex,
        float[] values
) {
    public RagChunkEmbedding {
        if (chunkId == null || chunkId.isBlank()) {
            throw new IllegalArgumentException("chunkId must not be blank");
        }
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
                || candidate instanceof RagChunkEmbedding other
                && inputIndex == other.inputIndex
                && chunkId.equals(other.chunkId)
                && Arrays.equals(values, other.values);
    }

    @Override
    public int hashCode() {
        int result = 31 * chunkId.hashCode() + Integer.hashCode(inputIndex);
        return 31 * result + Arrays.hashCode(values);
    }
}

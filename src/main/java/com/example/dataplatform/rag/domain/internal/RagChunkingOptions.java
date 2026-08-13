package com.example.dataplatform.rag.domain.internal;

public record RagChunkingOptions(
        int targetTokens,
        int maxTokens,
        int overlapTokens
) {
    public static final int DEFAULT_TARGET_TOKENS = 512;
    public static final int DEFAULT_MAX_TOKENS = 768;
    public static final int DEFAULT_OVERLAP_TOKENS = 96;

    public RagChunkingOptions {
        if (targetTokens <= 0) {
            throw new IllegalArgumentException("targetTokens must be positive");
        }
        if (maxTokens < targetTokens) {
            throw new IllegalArgumentException("maxTokens must be greater than or equal to targetTokens");
        }
        if (overlapTokens < 0 || overlapTokens >= targetTokens) {
            throw new IllegalArgumentException("overlapTokens must be non-negative and less than targetTokens");
        }
    }

    public static RagChunkingOptions defaults() {
        return new RagChunkingOptions(
                DEFAULT_TARGET_TOKENS,
                DEFAULT_MAX_TOKENS,
                DEFAULT_OVERLAP_TOKENS
        );
    }
}

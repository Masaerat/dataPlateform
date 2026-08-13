package com.example.dataplatform.rag.domain.internal;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

public record RagChunkEmbeddingResult(
        RagEmbeddingModel model,
        List<RagChunkEmbedding> embeddings,
        List<RagOversizedBlock> oversizedBlocks,
        List<RagBlockSplitFailure> splitFailures,
        RagEmbeddingBatchFailure batchFailure,
        int inputChunks,
        int attemptedBatches,
        int successfulBatches,
        long promptTokenCount,
        Duration duration,
        boolean completed
) {
    public RagChunkEmbeddingResult {
        Objects.requireNonNull(model, "model must not be null");
        embeddings = embeddings == null ? List.of() : List.copyOf(embeddings);
        oversizedBlocks = oversizedBlocks == null ? List.of() : List.copyOf(oversizedBlocks);
        splitFailures = splitFailures == null ? List.of() : List.copyOf(splitFailures);
        Objects.requireNonNull(duration, "duration must not be null");
        if (embeddings.stream().anyMatch(Objects::isNull)
                || oversizedBlocks.stream().anyMatch(Objects::isNull)
                || splitFailures.stream().anyMatch(Objects::isNull)) {
            throw new NullPointerException("Embedding result collections must not contain null elements");
        }
        if (inputChunks < 0 || attemptedBatches < 0 || successfulBatches < 0
                || successfulBatches > attemptedBatches || embeddings.size() > inputChunks
                || promptTokenCount < 0 || duration.isNegative()) {
            throw new IllegalArgumentException("Embedding result statistics are invalid");
        }
        for (int index = 0; index < embeddings.size(); index++) {
            RagChunkEmbedding embedding = embeddings.get(index);
            if (embedding.inputIndex() != index || embedding.values().length != model.dimensions()) {
                throw new IllegalArgumentException("Embeddings must match input order and model dimensions");
            }
        }
        if (completed) {
            if (batchFailure != null || embeddings.size() != inputChunks
                    || successfulBatches != attemptedBatches) {
                throw new IllegalArgumentException("Completed embedding result is inconsistent");
            }
        } else if (batchFailure == null
                || attemptedBatches != successfulBatches + 1
                || batchFailure.batchIndex() != successfulBatches
                || batchFailure.startInputIndex() != embeddings.size()) {
            throw new IllegalArgumentException(
                    "Incomplete embedding result must describe the failed batch after completed inputs");
        }
    }
}

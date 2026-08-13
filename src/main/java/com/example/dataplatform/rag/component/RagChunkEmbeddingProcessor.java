package com.example.dataplatform.rag.component;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.client.RagEmbeddingClient;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbedding;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagChunkingResult;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingBatchFailure;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingModel;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingVector;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class RagChunkEmbeddingProcessor {
    private final RagEmbeddingClient embeddingClient;

    public RagChunkEmbeddingProcessor(RagEmbeddingClient embeddingClient) {
        this.embeddingClient = Objects.requireNonNull(embeddingClient,
                "embeddingClient must not be null");
    }

    public RagChunkEmbeddingResult embed(RagChunkingResult chunkingResult) {
        Objects.requireNonNull(chunkingResult, "chunkingResult must not be null");
        RagEmbeddingModel model = Objects.requireNonNull(embeddingClient.model(),
                "embeddingClient.model must not be null");
        int batchSize = embeddingClient.maxBatchSize();
        if (batchSize <= 0) {
            throw new IllegalArgumentException("embeddingClient.maxBatchSize must be positive");
        }
        List<RagTextChunk> chunks = chunkingResult.chunks();
        validateChunkIds(chunks);

        long startedAt = System.nanoTime();
        List<RagChunkEmbedding> embeddings = new ArrayList<>(chunks.size());
        int attemptedBatches = 0;
        int successfulBatches = 0;
        long promptTokenCount = 0;

        for (int start = 0; start < chunks.size(); start += batchSize) {
            int end = Math.min(start + batchSize, chunks.size());
            List<RagTextChunk> batch = chunks.subList(start, end);
            attemptedBatches++;
            try {
                RagEmbeddingResult result = embeddingClient.embed(
                        batch.stream().map(RagTextChunk::embeddingText).toList(),
                        RagEmbeddingInputType.DOCUMENT
                );
                validateBatchResult(model, batch.size(), result);
                List<RagChunkEmbedding> batchEmbeddings = new ArrayList<>(batch.size());
                for (RagEmbeddingVector vector : result.vectors()) {
                    RagTextChunk chunk = batch.get(vector.inputIndex());
                    batchEmbeddings.add(new RagChunkEmbedding(
                            chunk.chunkId(), start + vector.inputIndex(), vector.values()));
                }
                long updatedPromptTokenCount = Math.addExact(
                        promptTokenCount, result.promptTokenCount());
                embeddings.addAll(batchEmbeddings);
                promptTokenCount = updatedPromptTokenCount;
                successfulBatches++;
            } catch (RuntimeException exception) {
                return result(chunkingResult, model, embeddings,
                        new RagEmbeddingBatchFailure(
                                attemptedBatches - 1,
                                start,
                                batch.stream().map(RagTextChunk::chunkId).toList(),
                                errorCode(exception),
                                safeMessage(exception)
                        ),
                        attemptedBatches,
                        successfulBatches,
                        promptTokenCount,
                        startedAt,
                        false);
            }
        }

        return result(chunkingResult, model, embeddings, null,
                attemptedBatches, successfulBatches, promptTokenCount, startedAt, true);
    }

    private void validateChunkIds(List<RagTextChunk> chunks) {
        Set<String> chunkIds = new HashSet<>();
        for (RagTextChunk chunk : chunks) {
            if (!chunkIds.add(chunk.chunkId())) {
                throw new IllegalArgumentException("chunkIds must be unique");
            }
        }
    }

    private void validateBatchResult(RagEmbeddingModel expectedModel,
                                     int expectedInputs,
                                     RagEmbeddingResult result) {
        if (result == null) {
            throw responseInvalid("Embedding client returned null result");
        }
        if (!expectedModel.equals(result.model())) {
            throw responseInvalid("Embedding result model does not match client model");
        }
        if (result.inputType() != RagEmbeddingInputType.DOCUMENT) {
            throw responseInvalid("Embedding result input type must be DOCUMENT");
        }
        if (result.inputCount() != expectedInputs || result.vectors().size() != expectedInputs) {
            throw responseInvalid("Embedding result count does not match batch size");
        }
    }

    private RagChunkEmbeddingResult result(RagChunkingResult chunkingResult,
                                           RagEmbeddingModel model,
                                           List<RagChunkEmbedding> embeddings,
                                           RagEmbeddingBatchFailure failure,
                                           int attemptedBatches,
                                           int successfulBatches,
                                           long promptTokenCount,
                                           long startedAt,
                                           boolean completed) {
        return new RagChunkEmbeddingResult(
                model,
                embeddings,
                chunkingResult.oversizedBlocks(),
                chunkingResult.splitFailures(),
                failure,
                chunkingResult.chunks().size(),
                attemptedBatches,
                successfulBatches,
                promptTokenCount,
                Duration.ofNanos(System.nanoTime() - startedAt),
                completed
        );
    }

    private ErrorCode errorCode(RuntimeException exception) {
        return exception instanceof BusinessException businessException
                ? businessException.getErrorCode()
                : ErrorCode.INTERNAL_ERROR;
    }

    private String safeMessage(RuntimeException exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank()
                ? exception.getClass().getSimpleName()
                : message;
    }

    private BusinessException responseInvalid(String message) {
        return new BusinessException(ErrorCode.RAG_EMBEDDING_RESPONSE_INVALID, message);
    }
}

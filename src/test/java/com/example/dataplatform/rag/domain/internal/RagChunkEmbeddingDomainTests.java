package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagChunkEmbeddingDomainTests {
    @Test
    void embeddingDefensivelyCopiesVectorValues() {
        float[] values = {1.0f, 2.0f};
        RagChunkEmbedding embedding = new RagChunkEmbedding("chunk-0", 0, values);

        values[0] = 99.0f;
        float[] returned = embedding.values();
        returned[1] = 88.0f;

        assertThat(embedding.values()).containsExactly(1.0f, 2.0f);
        assertThatThrownBy(() -> new RagChunkEmbedding(
                "chunk-0", 0, new float[]{Float.NaN}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void resultCopiesCollectionsAndRequiresStableInputOrderAndDimensions() {
        RagEmbeddingModel model = model();
        List<RagChunkEmbedding> source = new ArrayList<>();
        source.add(embedding("chunk-0", 0));

        RagChunkEmbeddingResult result = new RagChunkEmbeddingResult(
                model, source, List.of(), List.of(), null,
                1, 1, 1, 10, Duration.ofMillis(2), true);
        source.clear();

        assertThat(result.embeddings()).hasSize(1);
        assertThatThrownBy(() -> result.embeddings().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> completedResult(
                List.of(new RagChunkEmbedding("chunk-0", 1, new float[]{1.0f, 2.0f}))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Embeddings must match input order and model dimensions");
        assertThatThrownBy(() -> completedResult(
                List.of(new RagChunkEmbedding("chunk-0", 0, new float[]{1.0f}))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Embeddings must match input order and model dimensions");
    }

    @Test
    void completedAndIncompleteResultsRequireConsistentState() {
        RagEmbeddingBatchFailure failure = new RagEmbeddingBatchFailure(
                1, 1, List.of("chunk-1"),
                ErrorCode.RAG_EMBEDDING_REQUEST_FAILED, "model unavailable");

        RagChunkEmbeddingResult incomplete = new RagChunkEmbeddingResult(
                model(), List.of(embedding("chunk-0", 0)), List.of(), List.of(), failure,
                2, 2, 1, 10, Duration.ZERO, false);

        assertThat(incomplete.completed()).isFalse();
        assertThat(incomplete.batchFailure()).isEqualTo(failure);
        assertThatThrownBy(() -> new RagChunkEmbeddingResult(
                model(), List.of(embedding("chunk-0", 0)), List.of(), List.of(), null,
                2, 1, 1, 10, Duration.ZERO, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Incomplete embedding result must describe the failed batch after completed inputs");
        assertThatThrownBy(() -> new RagChunkEmbeddingResult(
                model(), List.of(embedding("chunk-0", 0)), List.of(), List.of(),
                new RagEmbeddingBatchFailure(
                        1, 0, List.of("chunk-1"),
                        ErrorCode.RAG_EMBEDDING_REQUEST_FAILED, "wrong start"),
                2, 2, 1, 10, Duration.ZERO, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Incomplete embedding result must describe the failed batch after completed inputs");
        assertThatThrownBy(() -> new RagChunkEmbeddingResult(
                model(), List.of(embedding("chunk-0", 0)), List.of(), List.of(), failure,
                2, 2, 1, 10, Duration.ZERO, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Completed embedding result is inconsistent");
    }

    @Test
    void batchFailureCopiesChunkIdsAndValidatesLocation() {
        List<String> chunkIds = new ArrayList<>(List.of("chunk-1", "chunk-2"));
        RagEmbeddingBatchFailure failure = new RagEmbeddingBatchFailure(
                1, 3, chunkIds, ErrorCode.RAG_EMBEDDING_REQUEST_FAILED, "timeout");
        chunkIds.clear();

        assertThat(failure.chunkIds()).containsExactly("chunk-1", "chunk-2");
        assertThatThrownBy(() -> failure.chunkIds().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new RagEmbeddingBatchFailure(
                -1, 0, List.of("chunk"), ErrorCode.INTERNAL_ERROR, "invalid"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private RagChunkEmbeddingResult completedResult(List<RagChunkEmbedding> embeddings) {
        return new RagChunkEmbeddingResult(
                model(), embeddings, List.of(), List.of(), null,
                1, 1, 1, 10, Duration.ZERO, true);
    }

    private RagEmbeddingModel model() {
        return new RagEmbeddingModel(RagEmbeddingProviderType.OLLAMA, "bge-m3", 2);
    }

    private RagChunkEmbedding embedding(String chunkId, int inputIndex) {
        return new RagChunkEmbedding(chunkId, inputIndex, new float[]{1.0f, 2.0f});
    }
}

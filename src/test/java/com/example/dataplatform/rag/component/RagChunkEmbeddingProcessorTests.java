package com.example.dataplatform.rag.component;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.client.RagEmbeddingClient;
import com.example.dataplatform.rag.domain.enums.RagBlockSplitFailureReason;
import com.example.dataplatform.rag.domain.enums.RagBlockSplitStrategy;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import com.example.dataplatform.rag.domain.enums.RagMarkdownBlockType;
import com.example.dataplatform.rag.domain.internal.RagBlockSplitFailure;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagChunkingResult;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingModel;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingVector;
import com.example.dataplatform.rag.domain.internal.RagOversizedBlock;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagChunkEmbeddingProcessorTests {
    @Test
    void embedsChunksInStableBatchesAndPreservesUpstreamDiagnostics() {
        RecordingClient client = new RecordingClient(3, -1);
        RagChunkingResult input = chunkingResult(7, true);

        RagChunkEmbeddingResult result = new RagChunkEmbeddingProcessor(client).embed(input);

        assertThat(result.completed()).isTrue();
        assertThat(result.inputChunks()).isEqualTo(7);
        assertThat(result.embeddings()).hasSize(7);
        assertThat(result.attemptedBatches()).isEqualTo(3);
        assertThat(result.successfulBatches()).isEqualTo(3);
        assertThat(result.promptTokenCount()).isEqualTo(70);
        assertThat(result.batchFailure()).isNull();
        assertThat(result.oversizedBlocks()).isEqualTo(input.oversizedBlocks());
        assertThat(result.splitFailures()).isEqualTo(input.splitFailures());
        assertThat(client.batchSizes()).containsExactly(3, 3, 1);
        assertThat(client.inputTypes()).containsOnly(RagEmbeddingInputType.DOCUMENT);
        for (int index = 0; index < result.embeddings().size(); index++) {
            assertThat(result.embeddings().get(index).chunkId()).isEqualTo("chunk-" + index);
            assertThat(result.embeddings().get(index).inputIndex()).isEqualTo(index);
            assertThat(result.embeddings().get(index).values())
                    .containsExactly((float) index, (float) (index + 1));
        }
    }

    @Test
    void stopsAfterFailedBatchAndReturnsCompletedPrefix() {
        RecordingClient client = new RecordingClient(4, 1);

        RagChunkEmbeddingResult result = new RagChunkEmbeddingProcessor(client)
                .embed(chunkingResult(11, false));

        assertThat(result.completed()).isFalse();
        assertThat(result.embeddings()).hasSize(4);
        assertThat(result.attemptedBatches()).isEqualTo(2);
        assertThat(result.successfulBatches()).isEqualTo(1);
        assertThat(result.promptTokenCount()).isEqualTo(40);
        assertThat(client.batchSizes()).containsExactly(4, 4);
        assertThat(result.batchFailure().batchIndex()).isEqualTo(1);
        assertThat(result.batchFailure().startInputIndex()).isEqualTo(4);
        assertThat(result.batchFailure().chunkIds())
                .containsExactly("chunk-4", "chunk-5", "chunk-6", "chunk-7");
        assertThat(result.batchFailure().errorCode())
                .isEqualTo(ErrorCode.RAG_EMBEDDING_REQUEST_FAILED);
    }

    @Test
    void processesRealCorpusChunkCountInExactly459SequentialBatches() {
        RecordingClient client = new RecordingClient(8, -1);

        RagChunkEmbeddingResult result = new RagChunkEmbeddingProcessor(client)
                .embed(chunkingResult(3_667, false));

        assertThat(result.completed()).isTrue();
        assertThat(result.embeddings()).hasSize(3_667);
        assertThat(result.attemptedBatches()).isEqualTo(459);
        assertThat(result.successfulBatches()).isEqualTo(459);
        assertThat(client.batchSizes()).hasSize(459);
        assertThat(client.batchSizes().subList(0, 458)).containsOnly(8);
        assertThat(client.batchSizes().getLast()).isEqualTo(3);
        assertThat(result.embeddings().getLast().chunkId()).isEqualTo("chunk-3666");
    }

    @Test
    void rejectsInvalidClientCapacityAndDuplicateChunkIdsBeforeCallingProvider() {
        RecordingClient invalidCapacity = new RecordingClient(0, -1);
        assertThatThrownBy(() -> new RagChunkEmbeddingProcessor(invalidCapacity)
                .embed(chunkingResult(1, false)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("embeddingClient.maxBatchSize must be positive");

        RecordingClient validClient = new RecordingClient(2, -1);
        RagTextChunk duplicate = chunk(0, "chunk-0");
        RagChunkingResult duplicateIds = new RagChunkingResult(
                List.of(duplicate, chunk(1, "chunk-0")), List.of(), List.of(), 1, 1, 1, 2);
        assertThatThrownBy(() -> new RagChunkEmbeddingProcessor(validClient).embed(duplicateIds))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("chunkIds must be unique");
        assertThat(validClient.batchSizes()).isEmpty();
    }

    @Test
    void convertsInvalidProviderResultIntoFailedBatchWithoutPartialCommit() {
        RagEmbeddingClient wrongModelClient = new RagEmbeddingClient() {
            @Override
            public RagEmbeddingModel model() {
                return RagChunkEmbeddingProcessorTests.this.model();
            }

            @Override
            public int maxBatchSize() {
                return 2;
            }

            @Override
            public RagEmbeddingResult embed(List<String> inputs, RagEmbeddingInputType inputType) {
                RagEmbeddingModel wrong = new RagEmbeddingModel(
                        RagEmbeddingProviderType.OLLAMA, "other-model", 2);
                return result(wrong, inputs, inputType);
            }
        };

        RagChunkEmbeddingResult result = new RagChunkEmbeddingProcessor(wrongModelClient)
                .embed(chunkingResult(3, false));

        assertThat(result.completed()).isFalse();
        assertThat(result.embeddings()).isEmpty();
        assertThat(result.attemptedBatches()).isEqualTo(1);
        assertThat(result.successfulBatches()).isZero();
        assertThat(result.batchFailure().errorCode())
                .isEqualTo(ErrorCode.RAG_EMBEDDING_RESPONSE_INVALID);
    }

    private RagChunkingResult chunkingResult(int count, boolean withDiagnostics) {
        List<RagTextChunk> chunks = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            chunks.add(chunk(index, "chunk-" + index));
        }
        List<RagOversizedBlock> oversized = withDiagnostics
                ? List.of(new RagOversizedBlock(
                "doc", "section", 0, "oversized", RagMarkdownBlockType.TABLE,
                List.of("Title"), 20, 25, "large", 900, 768))
                : List.of();
        List<RagBlockSplitFailure> failures = withDiagnostics
                ? List.of(new RagBlockSplitFailure(
                "doc", "section", "oversized", RagMarkdownBlockType.TABLE,
                RagBlockSplitStrategy.TABLE_ROWS_WITH_HEADER,
                RagBlockSplitFailureReason.ATOMIC_PART_EXCEEDS_LIMIT,
                900, 768, "row is too large"))
                : List.of();
        return new RagChunkingResult(
                chunks, oversized, failures, count == 0 ? 0 : 1, count == 0 ? 0 : 1, 1, count);
    }

    private RagTextChunk chunk(int index, String chunkId) {
        String raw = "raw-" + index;
        return new RagTextChunk(
                chunkId, "doc", index, "section", 0, List.of("Title"),
                index * 10, index * 10 + raw.length(), raw, "embedding-" + index,
                10, List.of("block-" + index), List.of(), 0, List.of());
    }

    private RagEmbeddingModel model() {
        return new RagEmbeddingModel(RagEmbeddingProviderType.OLLAMA, "bge-m3", 2);
    }

    private RagEmbeddingResult result(RagEmbeddingModel model,
                                      List<String> inputs,
                                      RagEmbeddingInputType inputType) {
        List<RagEmbeddingVector> vectors = inputs.stream()
                .map(input -> Integer.parseInt(input.substring("embedding-".length())))
                .map(index -> new RagEmbeddingVector(0, new float[]{index, index + 1}))
                .toList();
        List<RagEmbeddingVector> indexed = new ArrayList<>(vectors.size());
        for (int index = 0; index < vectors.size(); index++) {
            indexed.add(new RagEmbeddingVector(index, vectors.get(index).values()));
        }
        return new RagEmbeddingResult(
                model, inputType, indexed, inputs.size(), inputs.size() * 10L, Duration.ofMillis(1));
    }

    private final class RecordingClient implements RagEmbeddingClient {
        private final int maxBatchSize;
        private final int failedBatch;
        private final List<Integer> batchSizes = new ArrayList<>();
        private final List<RagEmbeddingInputType> inputTypes = new ArrayList<>();

        private RecordingClient(int maxBatchSize, int failedBatch) {
            this.maxBatchSize = maxBatchSize;
            this.failedBatch = failedBatch;
        }

        @Override
        public RagEmbeddingModel model() {
            return RagChunkEmbeddingProcessorTests.this.model();
        }

        @Override
        public int maxBatchSize() {
            return maxBatchSize;
        }

        @Override
        public RagEmbeddingResult embed(List<String> inputs, RagEmbeddingInputType inputType) {
            int batchIndex = batchSizes.size();
            batchSizes.add(inputs.size());
            inputTypes.add(inputType);
            if (batchIndex == failedBatch) {
                throw new BusinessException(
                        ErrorCode.RAG_EMBEDDING_REQUEST_FAILED, "model unavailable");
            }
            return result(model(), inputs, inputType);
        }

        private List<Integer> batchSizes() {
            return List.copyOf(batchSizes);
        }

        private List<RagEmbeddingInputType> inputTypes() {
            return List.copyOf(inputTypes);
        }
    }
}

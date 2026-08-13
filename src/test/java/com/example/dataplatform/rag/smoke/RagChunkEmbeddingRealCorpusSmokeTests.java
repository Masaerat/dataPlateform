package com.example.dataplatform.rag.smoke;

import com.example.dataplatform.config.RagEmbeddingProperties;
import com.example.dataplatform.config.RagTokenizationProperties;
import com.example.dataplatform.rag.client.OllamaEmbeddingClient;
import com.example.dataplatform.rag.component.BgeM3TokenCounter;
import com.example.dataplatform.rag.component.RagChunkEmbeddingProcessor;
import com.example.dataplatform.rag.component.RagDocumentCanonicalizer;
import com.example.dataplatform.rag.component.RagMarkdownSegmenter;
import com.example.dataplatform.rag.component.RagSnapshotReader;
import com.example.dataplatform.rag.component.RagTextChunker;
import com.example.dataplatform.rag.domain.internal.RagChunkingOptions;
import com.example.dataplatform.rag.domain.internal.RagChunkingResult;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RagChunkEmbeddingRealCorpusSmokeTests {
    private static final int SAMPLE_CHUNKS = 2;
    private static final int SAMPLE_MAX_TOKENS = 128;

    @Test
    @EnabledIfSystemProperty(named = "rag.snapshot.root", matches = ".+")
    @EnabledIfSystemProperty(named = "rag.tokenization.tokenizer-path", matches = ".+")
    @EnabledIfSystemProperty(named = "rag.embedding.smoke.enabled", matches = "true")
    void embedsRealChunksInStableOrderAndPreservesUpstreamDiagnostics() {
        Path root = Path.of(System.getProperty("rag.snapshot.root")).toAbsolutePath().normalize();
        RagTokenizationProperties tokenizationProperties = new RagTokenizationProperties();
        tokenizationProperties.setTokenizerPath(Path.of(
                System.getProperty("rag.tokenization.tokenizer-path")));

        var scanResult = new RagSnapshotReader(new ObjectMapper()).scan(root);
        var canonicalResult = new RagDocumentCanonicalizer().canonicalize(scanResult.documents());
        var segmentationResult = new RagMarkdownSegmenter().segment(canonicalResult.documents());
        try (BgeM3TokenCounter tokenCounter = new BgeM3TokenCounter(tokenizationProperties)) {
            RagChunkingResult fullResult = new RagTextChunker(
                    tokenCounter, RagChunkingOptions.defaults()).chunk(segmentationResult);
            List<RagTextChunk> sampleChunks = fullResult.chunks().stream()
                    .filter(chunk -> chunk.tokenCount() <= SAMPLE_MAX_TOKENS)
                    .limit(SAMPLE_CHUNKS)
                    .toList();
            int sampleDocuments = (int) sampleChunks.stream()
                    .map(RagTextChunk::documentId)
                    .distinct()
                    .count();
            RagChunkingResult sample = new RagChunkingResult(
                    sampleChunks,
                    fullResult.oversizedBlocks(),
                    fullResult.splitFailures(),
                    sampleDocuments,
                    sampleDocuments,
                    fullResult.inputSections(),
                    fullResult.inputBlocks()
            );

            var result = new RagChunkEmbeddingProcessor(client()).embed(sample);

            assertThat(sampleChunks).hasSize(SAMPLE_CHUNKS);
            assertThat(result.completed())
                    .describedAs("batch failure: %s", result.batchFailure())
                    .isTrue();
            assertThat(result.attemptedBatches()).isEqualTo(SAMPLE_CHUNKS);
            assertThat(result.successfulBatches()).isEqualTo(SAMPLE_CHUNKS);
            assertThat(result.embeddings()).hasSize(SAMPLE_CHUNKS);
            assertThat(result.oversizedBlocks()).isEqualTo(fullResult.oversizedBlocks());
            assertThat(result.splitFailures()).isEqualTo(fullResult.splitFailures());
            assertThat(result.oversizedBlocks()).isEmpty();
            assertThat(result.splitFailures()).isEmpty();
            for (int index = 0; index < SAMPLE_CHUNKS; index++) {
                assertThat(result.embeddings().get(index).chunkId())
                        .isEqualTo(sampleChunks.get(index).chunkId());
                assertThat(result.embeddings().get(index).inputIndex()).isEqualTo(index);
                assertThat(result.embeddings().get(index).values()).hasSize(expectedDimensions());
            }

            System.out.printf(
                    "RAG batch embedding smoke: corpusChunks=%d, sampleChunks=%d, batches=%d, "
                            + "dimensions=%d, promptTokens=%d, durationMs=%d, oversized=%d, splitFailures=%d%n",
                    fullResult.chunks().size(), result.embeddings().size(),
                    result.successfulBatches(), result.model().dimensions(),
                    result.promptTokenCount(), result.duration().toMillis(),
                    result.oversizedBlocks().size(), result.splitFailures().size()
            );
        }
    }

    private OllamaEmbeddingClient client() {
        RagEmbeddingProperties properties = new RagEmbeddingProperties();
        properties.setBaseUrl(System.getProperty(
                "rag.embedding.base-url", "http://127.0.0.1:11434"));
        properties.setModel(System.getProperty("rag.embedding.model", "bge-m3"));
        properties.setExpectedDimensions(expectedDimensions());
        properties.setBatchSize(1);
        properties.setConnectTimeoutSeconds(5);
        properties.setRequestTimeoutSeconds(300);
        properties.setTruncate(false);
        return new OllamaEmbeddingClient(properties, new ObjectMapper());
    }

    private int expectedDimensions() {
        return Integer.getInteger("rag.embedding.expected-dimensions", 1024);
    }
}

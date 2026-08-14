package com.example.dataplatform.rag.smoke;

import com.example.dataplatform.config.RagIndexProperties;
import com.example.dataplatform.config.RagTokenizationProperties;
import com.example.dataplatform.rag.component.BgeM3TokenCounter;
import com.example.dataplatform.rag.component.RagDocumentCanonicalizer;
import com.example.dataplatform.rag.component.RagMarkdownSegmenter;
import com.example.dataplatform.rag.component.RagSnapshotReader;
import com.example.dataplatform.rag.component.RagTextChunker;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbedding;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagChunkingOptions;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingModel;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;
import com.example.dataplatform.rag.domain.internal.RagTextSearchRequest;
import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.example.dataplatform.rag.retrieval.RagBm25Retriever;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RagBm25RealCorpusSmokeTests {
    private static final int EXPECTED_DOCUMENTS = 378;
    private static final int EXPECTED_CHUNKS = 3_667;
    private static final int EMBEDDING_DIMENSIONS = 1_024;

    @TempDir
    Path temporaryDirectory;

    @Test
    @EnabledIfSystemProperty(named = "rag.snapshot.root", matches = ".+")
    @EnabledIfSystemProperty(named = "rag.tokenization.tokenizer-path", matches = ".+")
    void retrievesStableWorkspaceFilteredHitsFromEntireConfiguredCorpus() {
        Path snapshotRoot = Path.of(System.getProperty("rag.snapshot.root"))
                .toAbsolutePath().normalize();
        RagTokenizationProperties tokenizationProperties = new RagTokenizationProperties();
        tokenizationProperties.setTokenizerPath(Path.of(
                System.getProperty("rag.tokenization.tokenizer-path")));
        ObjectMapper objectMapper = new ObjectMapper();

        var scanResult = new RagSnapshotReader(objectMapper).scan(snapshotRoot);
        var canonicalResult = new RagDocumentCanonicalizer().canonicalize(scanResult.documents());
        var segmentationResult = new RagMarkdownSegmenter().segment(canonicalResult.documents());
        try (BgeM3TokenCounter tokenCounter = new BgeM3TokenCounter(tokenizationProperties)) {
            var chunkingResult = new RagTextChunker(tokenCounter, RagChunkingOptions.defaults())
                    .chunk(segmentationResult);
            RagChunkEmbeddingResult embeddings = deterministicEmbeddings(chunkingResult.chunks());
            RagIndexProperties indexProperties = new RagIndexProperties();
            indexProperties.setRootDirectory(temporaryDirectory.resolve("rag-index"));
            RagLuceneIndexPublisher publisher = new RagLuceneIndexPublisher(
                    indexProperties, objectMapper);
            publisher.publish(chunkingResult, embeddings, canonicalResult.documents());

            String workspaceKey = canonicalResult.documents().getFirst()
                    .primarySource().workspaceKey();
            RagBm25Retriever retriever = new RagBm25Retriever(publisher, objectMapper);
            RagTextSearchRequest request = new RagTextSearchRequest(
                    "白盒测试", List.of(workspaceKey), 10);
            var first = retriever.search(request);
            var second = retriever.search(request);

            assertThat(canonicalResult.documents()).hasSize(EXPECTED_DOCUMENTS);
            assertThat(chunkingResult.chunks()).hasSize(EXPECTED_CHUNKS);
            assertThat(first.hits()).isNotEmpty().hasSizeLessThanOrEqualTo(request.topK());
            assertThat(second.hits()).isEqualTo(first.hits());
            assertThat(first.hits()).allSatisfy(hit ->
                    assertThat(hit.sources()).anySatisfy(source ->
                            assertThat(source.workspaceKey()).isEqualTo(workspaceKey)));
            assertThat(first.hits().getFirst().rawMarkdown()
                    + String.join("", first.hits().getFirst().headingPath())
                    + first.hits().getFirst().primarySource().docName())
                    .contains("白盒");

            System.out.printf(
                    "RAG BM25 smoke: documents=%d, chunks=%d, workspace=%s, query=%s, "
                            + "hits=%d, topChunk=%s, topScore=%.4f, durationMs=%d%n",
                    canonicalResult.documents().size(), chunkingResult.chunks().size(),
                    workspaceKey, request.queryText(), first.hits().size(),
                    first.hits().getFirst().chunkId(), first.hits().getFirst().score(),
                    first.duration().toMillis());
        }
    }

    private RagChunkEmbeddingResult deterministicEmbeddings(List<RagTextChunk> chunks) {
        RagEmbeddingModel model = new RagEmbeddingModel(
                RagEmbeddingProviderType.OLLAMA, "bge-m3", EMBEDDING_DIMENSIONS);
        List<RagChunkEmbedding> embeddings = java.util.stream.IntStream.range(0, chunks.size())
                .mapToObj(index -> new RagChunkEmbedding(
                        chunks.get(index).chunkId(), index, deterministicVector(chunks.get(index))))
                .toList();
        long promptTokens = chunks.stream().mapToLong(RagTextChunk::tokenCount).sum();
        return new RagChunkEmbeddingResult(
                model, embeddings, List.of(), List.of(), null, chunks.size(), 1, 1,
                promptTokens, Duration.ZERO, true);
    }

    private float[] deterministicVector(RagTextChunk chunk) {
        float[] vector = new float[EMBEDDING_DIMENSIONS];
        vector[Math.floorMod(chunk.chunkId().hashCode(), EMBEDDING_DIMENSIONS)] = 1.0f;
        return vector;
    }
}

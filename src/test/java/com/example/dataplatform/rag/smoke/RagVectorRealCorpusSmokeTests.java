package com.example.dataplatform.rag.smoke;

import com.example.dataplatform.config.RagIndexProperties;
import com.example.dataplatform.config.RagTokenizationProperties;
import com.example.dataplatform.rag.client.RagEmbeddingClient;
import com.example.dataplatform.rag.component.BgeM3TokenCounter;
import com.example.dataplatform.rag.component.RagDocumentCanonicalizer;
import com.example.dataplatform.rag.component.RagMarkdownSegmenter;
import com.example.dataplatform.rag.component.RagSnapshotReader;
import com.example.dataplatform.rag.component.RagTextChunker;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import com.example.dataplatform.rag.domain.internal.RagCanonicalDocument;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbedding;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagChunkingOptions;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingModel;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingVector;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;
import com.example.dataplatform.rag.domain.internal.RagTextSearchRequest;
import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.example.dataplatform.rag.retrieval.RagVectorRetriever;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class RagVectorRealCorpusSmokeTests {
    private static final int EXPECTED_DOCUMENTS = 378;
    private static final int EXPECTED_CHUNKS = 3_667;
    private static final int EMBEDDING_DIMENSIONS = 1_024;
    private static final RagEmbeddingModel MODEL = new RagEmbeddingModel(
            RagEmbeddingProviderType.OLLAMA, "bge-m3", EMBEDDING_DIMENSIONS);

    @TempDir
    Path temporaryDirectory;

    @Test
    @EnabledIfSystemProperty(named = "rag.snapshot.root", matches = ".+")
    @EnabledIfSystemProperty(named = "rag.tokenization.tokenizer-path", matches = ".+")
    void retrievesStableWorkspaceFilteredNearestChunksFromEntireConfiguredCorpus() {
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
            Map<String, RagCanonicalDocument> documentsById = canonicalResult.documents().stream()
                    .collect(Collectors.toMap(RagCanonicalDocument::documentId, Function.identity()));
            String workspaceKey = canonicalResult.documents().getFirst()
                    .primarySource().workspaceKey();
            RagTextChunk target = chunkingResult.chunks().stream()
                    .filter(chunk -> documentsById.get(chunk.documentId()).sources().stream()
                            .anyMatch(source -> source.workspaceKey().equals(workspaceKey)))
                    .findFirst()
                    .orElseThrow();
            float[] queryVector = deterministicVector(target);
            RagChunkEmbeddingResult embeddings = deterministicEmbeddings(chunkingResult.chunks());
            RagIndexProperties indexProperties = new RagIndexProperties();
            indexProperties.setRootDirectory(temporaryDirectory.resolve("rag-index"));
            RagLuceneIndexPublisher publisher = new RagLuceneIndexPublisher(
                    indexProperties, objectMapper);
            publisher.publish(chunkingResult, embeddings, canonicalResult.documents());

            RagVectorRetriever retriever = new RagVectorRetriever(
                    new FixedQueryEmbeddingClient(queryVector), publisher, objectMapper);
            RagTextSearchRequest request = new RagTextSearchRequest(
                    "用于验证完整语料向量召回", List.of(workspaceKey), 10);
            var first = retriever.search(request);
            var second = retriever.search(request);

            assertThat(canonicalResult.documents()).hasSize(EXPECTED_DOCUMENTS);
            assertThat(chunkingResult.chunks()).hasSize(EXPECTED_CHUNKS);
            assertThat(first.hits()).hasSize(10);
            assertThat(first.hits().getFirst().chunkId()).isEqualTo(target.chunkId());
            assertThat(first.hits().getFirst().score()).isGreaterThanOrEqualTo(0.999f);
            assertThat(second.hits()).isEqualTo(first.hits());
            assertThat(first.hits()).allSatisfy(hit ->
                    assertThat(hit.sources()).anySatisfy(source ->
                            assertThat(source.workspaceKey()).isEqualTo(workspaceKey)));

            System.out.printf(
                    "RAG vector smoke: documents=%d, chunks=%d, workspace=%s, hits=%d, "
                            + "targetChunk=%s, topChunk=%s, topScore=%.4f, durationMs=%d%n",
                    canonicalResult.documents().size(), chunkingResult.chunks().size(),
                    workspaceKey, first.hits().size(), target.chunkId(),
                    first.hits().getFirst().chunkId(), first.hits().getFirst().score(),
                    first.duration().toMillis());
        }
    }

    private RagChunkEmbeddingResult deterministicEmbeddings(List<RagTextChunk> chunks) {
        List<RagChunkEmbedding> embeddings = java.util.stream.IntStream.range(0, chunks.size())
                .mapToObj(index -> new RagChunkEmbedding(
                        chunks.get(index).chunkId(), index,
                        deterministicVector(chunks.get(index))))
                .toList();
        long promptTokens = chunks.stream().mapToLong(RagTextChunk::tokenCount).sum();
        return new RagChunkEmbeddingResult(
                MODEL, embeddings, List.of(), List.of(), null, chunks.size(), 1, 1,
                promptTokens, Duration.ZERO, true);
    }

    private float[] deterministicVector(RagTextChunk chunk) {
        long seed = 1_125_899_906_842_597L;
        for (int index = 0; index < chunk.chunkId().length(); index++) {
            seed = 31L * seed + chunk.chunkId().charAt(index);
        }
        SplittableRandom random = new SplittableRandom(seed);
        float[] vector = new float[EMBEDDING_DIMENSIONS];
        for (int index = 0; index < vector.length; index++) {
            vector[index] = (float) random.nextDouble(-1.0, 1.0);
        }
        return vector;
    }

    private static final class FixedQueryEmbeddingClient implements RagEmbeddingClient {
        private final float[] queryVector;

        private FixedQueryEmbeddingClient(float[] queryVector) {
            this.queryVector = queryVector.clone();
        }

        @Override
        public RagEmbeddingModel model() {
            return MODEL;
        }

        @Override
        public int maxBatchSize() {
            return 8;
        }

        @Override
        public RagEmbeddingResult embed(List<String> inputs,
                                        RagEmbeddingInputType inputType) {
            assertThat(inputs).hasSize(1);
            assertThat(inputType).isEqualTo(RagEmbeddingInputType.QUERY);
            return new RagEmbeddingResult(
                    MODEL, inputType, List.of(new RagEmbeddingVector(0, queryVector)),
                    1, 12, Duration.ZERO);
        }
    }
}

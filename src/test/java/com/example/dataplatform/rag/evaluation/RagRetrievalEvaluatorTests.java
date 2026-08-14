package com.example.dataplatform.rag.evaluation;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.RagIndexProperties;
import com.example.dataplatform.rag.client.RagEmbeddingClient;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import com.example.dataplatform.rag.domain.enums.RagRetrievalRoute;
import com.example.dataplatform.rag.domain.internal.RagCanonicalDocument;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbedding;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagChunkingResult;
import com.example.dataplatform.rag.domain.internal.RagDocumentSource;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingModel;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingVector;
import com.example.dataplatform.rag.domain.internal.RagEvaluationCase;
import com.example.dataplatform.rag.domain.internal.RagEvaluationOptions;
import com.example.dataplatform.rag.domain.internal.RagEvaluationRouteSummary;
import com.example.dataplatform.rag.domain.internal.RagEvaluationTarget;
import com.example.dataplatform.rag.domain.internal.RagHybridSearchOptions;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;
import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.example.dataplatform.rag.retrieval.RagHybridRetriever;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagRetrievalEvaluatorTests {
    private static final RagEmbeddingModel MODEL = new RagEmbeddingModel(
            RagEmbeddingProviderType.OLLAMA, "test-model", 3);

    @TempDir
    Path temporaryDirectory;

    private FixedEmbeddingClient embeddingClient;
    private RagRetrievalEvaluator evaluator;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        RagIndexProperties properties = new RagIndexProperties();
        properties.setRootDirectory(temporaryDirectory.resolve("rag-index"));
        RagLuceneIndexPublisher publisher = new RagLuceneIndexPublisher(
                properties, objectMapper);
        Fixture fixture = fixture();
        publisher.publish(fixture.chunking(), fixture.embeddings(), fixture.documents());
        embeddingClient = new FixedEmbeddingClient(Map.of(
                "数据库如何使用备份恢复", new float[]{1.0f, 0.0f, 0.0f},
                "员工怎样申请休假", new float[]{0.0f, 1.0f, 0.0f}));
        evaluator = new RagRetrievalEvaluator(
                new RagHybridRetriever(embeddingClient, publisher, objectMapper));
    }

    @Test
    void evaluatesThreeRoutesOnOneSnapshotWithOneEmbeddingPerCase() {
        List<RagEvaluationCase> cases = List.of(
                evaluationCase("database", "数据库如何使用备份恢复", "doc-database"),
                evaluationCase("leave", "员工怎样申请休假", "doc-leave"));
        RagEvaluationOptions options = new RagEvaluationOptions(
                List.of(1, 2), new RagHybridSearchOptions(3, 3, 60));

        var report = evaluator.evaluate(cases, options);

        assertThat(embeddingClient.calls).isEqualTo(cases.size());
        assertThat(embeddingClient.inputTypes)
                .containsOnly(RagEmbeddingInputType.QUERY);
        assertThat(report.caseResults()).hasSize(2)
                .allSatisfy(result -> {
                    assertThat(result.indexVersionId()).isEqualTo(report.indexVersionId());
                    assertThat(result.routeResults()).hasSize(3);
                });
        assertThat(report.routeSummaries()).extracting(RagEvaluationRouteSummary::route)
                .containsExactly(RagRetrievalRoute.BM25,
                        RagRetrievalRoute.VECTOR, RagRetrievalRoute.HYBRID);
        RagEvaluationRouteSummary hybrid = report.routeSummaries().stream()
                .filter(summary -> summary.route() == RagRetrievalRoute.HYBRID)
                .findFirst().orElseThrow();
        assertThat(hybrid.metrics().getFirst().hitRate()).isEqualTo(1.0d);
        assertThat(hybrid.metrics().getFirst().recall()).isEqualTo(1.0d);
        assertThat(hybrid.metrics().getFirst().meanReciprocalRank()).isEqualTo(1.0d);
    }

    @Test
    void matchesExpectedDocumentAgainstAnyIndexedSource() {
        RagEvaluationCase secondarySourceCase = new RagEvaluationCase(
                "secondary", "数据库如何使用备份恢复", List.of("workspace-secondary"),
                List.of(new RagEvaluationTarget(
                        "workspace-secondary", "doc-database-copy", null)));

        var report = evaluator.evaluate(
                List.of(secondarySourceCase),
                new RagEvaluationOptions(
                        List.of(1), new RagHybridSearchOptions(3, 3, 60)));

        assertThat(report.routeSummaries()).allSatisfy(summary -> {
            assertThat(summary.metrics().getFirst().hitRate()).isEqualTo(1.0d);
            assertThat(summary.metrics().getFirst().recall()).isEqualTo(1.0d);
        });
    }

    @Test
    void rejectsDuplicateIdsAndAddsCaseIdToRouteFailure() {
        RagEvaluationCase duplicated = evaluationCase(
                "duplicate", "数据库如何使用备份恢复", "doc-database");
        assertThatThrownBy(() -> evaluator.evaluate(List.of(duplicated, duplicated)))
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(ErrorCode.RAG_EVALUATION_INPUT_INVALID));

        RagEvaluationCase unknownQuery = evaluationCase(
                "broken-query", "没有配置的查询向量", "doc-database");
        assertThatThrownBy(() -> evaluator.evaluate(List.of(unknownQuery)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("broken-query")
                .hasMessageContaining("RAG_EMBEDDING_REQUEST_FAILED")
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(ErrorCode.RAG_EVALUATION_FAILED));
    }

    private RagEvaluationCase evaluationCase(String caseId,
                                              String query,
                                              String dentryUuid) {
        return new RagEvaluationCase(
                caseId,
                query,
                List.of("workspace"),
                List.of(new RagEvaluationTarget("workspace", dentryUuid, null)));
    }

    private Fixture fixture() {
        List<TestDocument> testDocuments = List.of(
                document("database", "数据库备份恢复流程", new float[]{1.0f, 0.0f, 0.0f}),
                document("leave", "员工休假请假审批流程", new float[]{0.0f, 1.0f, 0.0f}),
                document("release", "前端静态资源发布流程", new float[]{0.0f, 0.0f, 1.0f}));
        List<RagCanonicalDocument> documents = testDocuments.stream()
                .map(TestDocument::document).toList();
        List<RagTextChunk> chunks = testDocuments.stream().map(TestDocument::chunk).toList();
        List<RagChunkEmbedding> embeddings = new ArrayList<>();
        for (int index = 0; index < chunks.size(); index++) {
            embeddings.add(new RagChunkEmbedding(
                    chunks.get(index).chunkId(), index,
                    testDocuments.get(index).embedding()));
        }
        return new Fixture(
                documents,
                new RagChunkingResult(chunks, List.of(), List.of(),
                        chunks.size(), chunks.size(), chunks.size(), chunks.size()),
                new RagChunkEmbeddingResult(
                        MODEL, embeddings, List.of(), List.of(), null,
                        chunks.size(), 1, 1, 30L, Duration.ZERO, true));
    }

    private TestDocument document(String suffix, String text, float[] embedding) {
        RagDocumentSource primary = source("workspace", suffix, "doc-" + suffix);
        List<RagDocumentSource> sources = new ArrayList<>();
        sources.add(primary);
        if (suffix.equals("database")) {
            sources.add(source(
                    "workspace-secondary", suffix + "-copy", "doc-database-copy"));
        }
        RagCanonicalDocument document = new RagCanonicalDocument(
                "canonical-" + suffix,
                text,
                "content-hash-" + suffix,
                primary,
                sources);
        RagTextChunk chunk = new RagTextChunk(
                "chunk-" + suffix,
                document.documentId(),
                0,
                "section-" + suffix,
                0,
                List.of(text),
                0,
                text.length(),
                text,
                "Heading path: " + text + "\n\n" + text,
                10,
                List.of("block-" + suffix),
                List.of(),
                0,
                List.of());
        return new TestDocument(document, chunk, embedding);
    }

    private RagDocumentSource source(String workspaceKey,
                                     String suffix,
                                     String dentryUuid) {
        return new RagDocumentSource(
                workspaceKey,
                workspaceKey,
                dentryUuid,
                suffix,
                suffix,
                false,
                null,
                0,
                List.of(),
                temporaryDirectory.resolve("source-" + suffix),
                "source-hash-" + suffix);
    }

    private static final class FixedEmbeddingClient implements RagEmbeddingClient {
        private final Map<String, float[]> queryVectors;
        private int calls;
        private final List<RagEmbeddingInputType> inputTypes = new ArrayList<>();

        private FixedEmbeddingClient(Map<String, float[]> queryVectors) {
            this.queryVectors = new LinkedHashMap<>();
            queryVectors.forEach((query, vector) ->
                    this.queryVectors.put(query, vector.clone()));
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
            calls++;
            inputTypes.add(inputType);
            float[] vector = queryVectors.get(inputs.getFirst());
            if (vector == null) {
                throw new BusinessException(
                        ErrorCode.RAG_EMBEDDING_REQUEST_FAILED, "Unknown test query");
            }
            return new RagEmbeddingResult(
                    MODEL,
                    inputType,
                    List.of(new RagEmbeddingVector(0, vector)),
                    1,
                    5,
                    Duration.ZERO);
        }
    }

    private record TestDocument(
            RagCanonicalDocument document,
            RagTextChunk chunk,
            float[] embedding
    ) {
        private TestDocument {
            embedding = embedding.clone();
        }

        @Override
        public float[] embedding() {
            return embedding.clone();
        }
    }

    private record Fixture(
            List<RagCanonicalDocument> documents,
            RagChunkingResult chunking,
            RagChunkEmbeddingResult embeddings
    ) {
    }
}

package com.example.dataplatform.rag.retrieval;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.RagIndexProperties;
import com.example.dataplatform.rag.client.RagEmbeddingClient;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import com.example.dataplatform.rag.domain.internal.RagCanonicalDocument;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbedding;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagChunkingResult;
import com.example.dataplatform.rag.domain.internal.RagDocumentSource;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingModel;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingVector;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;
import com.example.dataplatform.rag.domain.internal.RagTextSearchRequest;
import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagVectorRetrieverTests {
    private static final RagEmbeddingModel MODEL = new RagEmbeddingModel(
            RagEmbeddingProviderType.OLLAMA, "bge-m3", 4);
    private static final float[] QUERY_VECTOR = {1.0f, 0.0f, 0.0f, 0.0f};

    @TempDir
    Path temporaryDirectory;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void embedsQueryOnceAndRetrievesNearestChunkWithStoredMetadata() {
        Fixture fixture = fixture(List.of(
                document("recovery", "software", "故障恢复指南",
                        "数据库故障恢复和备份说明。", vector(1.0f, 0.0f)),
                document("daily", "software", "日常巡检",
                        "软件平台日常巡检说明。", vector(0.1f, 0.99f)),
                document("product", "product", "产品路线图",
                        "产品迭代路线图。", vector(0.6f, 0.8f))
        ));
        RagLuceneIndexPublisher publisher = publisher();
        publisher.publish(fixture.chunking(), fixture.embeddings(), fixture.documents());
        CapturingEmbeddingClient client = client(MODEL, MODEL, QUERY_VECTOR);

        var result = retriever(client, publisher).search(
                new RagTextSearchRequest("数据库损坏后怎样恢复", List.of("software"), 10));

        assertThat(result.hits()).hasSize(2);
        assertThat(result.hits().getFirst().documentId()).isEqualTo("doc-recovery");
        assertThat(result.hits().getFirst().rawMarkdown()).contains("备份说明");
        assertThat(result.hits().getFirst().headingPath()).containsExactly("故障恢复指南");
        assertThat(result.hits().getFirst().primarySource().workspaceKey())
                .isEqualTo("software");
        assertThat(result.queryModel()).isEqualTo(MODEL);
        assertThat(result.queryPromptTokenCount()).isEqualTo(7);
        assertThat(result.queryEmbeddingDuration()).isEqualTo(Duration.ofMillis(2));
        assertThat(client.calls).isEqualTo(1);
        assertThat(client.lastInputs).containsExactly("数据库损坏后怎样恢复");
        assertThat(client.lastInputType).isEqualTo(RagEmbeddingInputType.QUERY);
    }

    @Test
    void filtersOneOrMoreWorkspacesIncludingSecondarySourcesAndHonorsTopK() {
        RagDocumentSource primary = source("shared", "software", "共享恢复说明");
        RagDocumentSource secondary = source("shared-copy", "archive", "归档恢复说明");
        Fixture fixture = fixture(List.of(
                document("shared", primary, List.of(primary, secondary),
                        "共享数据库恢复说明。", vector(1.0f, 0.0f)),
                document("product", "product", "产品说明",
                        "产品计划说明。", vector(0.98f, 0.2f)),
                document("other", "other", "设备说明",
                        "设备维护说明。", vector(0.0f, 1.0f))
        ));
        RagLuceneIndexPublisher publisher = publisher();
        publisher.publish(fixture.chunking(), fixture.embeddings(), fixture.documents());
        RagVectorRetriever retriever = retriever(
                client(MODEL, MODEL, QUERY_VECTOR), publisher);

        var archiveOnly = retriever.search(
                new RagTextSearchRequest("恢复", List.of("archive"), 10));
        var selected = retriever.search(
                new RagTextSearchRequest("恢复", List.of("archive", "product"), 1));

        assertThat(archiveOnly.hits()).hasSize(1);
        assertThat(archiveOnly.hits().getFirst().primarySource().workspaceKey())
                .isEqualTo("software");
        assertThat(archiveOnly.hits().getFirst().sources())
                .anySatisfy(source -> assertThat(source.workspaceKey()).isEqualTo("archive"));
        assertThat(selected.hits()).hasSize(1);
        assertThat(selected.hits().getFirst().chunkId()).isEqualTo("chunk-shared");
    }

    @Test
    void rejectsDeclaredOrReturnedModelMismatchAndInvalidEmbeddingPurpose() {
        Fixture fixture = fixture(List.of(document(
                "first", "software", "平台说明", "软件平台说明。", vector(1.0f, 0.0f))));
        RagLuceneIndexPublisher publisher = publisher();
        publisher.publish(fixture.chunking(), fixture.embeddings(), fixture.documents());
        RagEmbeddingModel otherModel = new RagEmbeddingModel(
                RagEmbeddingProviderType.OPENAI_COMPATIBLE, "other-model", 4);
        CapturingEmbeddingClient declaredMismatch = client(
                otherModel, otherModel, QUERY_VECTOR);
        CapturingEmbeddingClient returnedMismatch = client(
                MODEL, otherModel, QUERY_VECTOR);
        CapturingEmbeddingClient wrongPurpose = client(MODEL, MODEL, QUERY_VECTOR);
        wrongPurpose.resultInputType = RagEmbeddingInputType.DOCUMENT;

        assertModelMismatch(() -> retriever(declaredMismatch, publisher).search(
                new RagTextSearchRequest("平台", List.of("software"), 10)));
        assertThat(declaredMismatch.calls).isZero();
        assertModelMismatch(() -> retriever(returnedMismatch, publisher).search(
                new RagTextSearchRequest("平台", List.of("software"), 10)));
        assertThat(returnedMismatch.calls).isEqualTo(1);
        assertThatThrownBy(() -> retriever(wrongPurpose, publisher).search(
                new RagTextSearchRequest("平台", List.of("software"), 10)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RAG_EMBEDDING_RESPONSE_INVALID);
    }

    @Test
    void preservesEmbeddingBusinessFailureAndRejectsNullRequest() {
        Fixture fixture = fixture(List.of(document(
                "first", "software", "平台说明", "软件平台说明。", vector(1.0f, 0.0f))));
        RagLuceneIndexPublisher publisher = publisher();
        publisher.publish(fixture.chunking(), fixture.embeddings(), fixture.documents());
        CapturingEmbeddingClient failingClient = client(MODEL, MODEL, QUERY_VECTOR);
        failingClient.failure = new BusinessException(
                ErrorCode.RAG_EMBEDDING_REQUEST_FAILED, "model unavailable");
        RagVectorRetriever retriever = retriever(failingClient, publisher);

        assertThatThrownBy(() -> retriever.search(
                new RagTextSearchRequest("平台", List.of("software"), 10)))
                .isSameAs(failingClient.failure);
        assertThatThrownBy(() -> retriever.search(null))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RAG_RETRIEVAL_INPUT_INVALID);
    }

    @Test
    void reportsUnavailableAndInvalidCurrentIndexesWithoutCallingModel() throws Exception {
        RagLuceneIndexPublisher publisher = publisher();
        CapturingEmbeddingClient client = client(MODEL, MODEL, QUERY_VECTOR);
        RagTextSearchRequest request = new RagTextSearchRequest(
                "平台", List.of("software"), 10);

        assertThatThrownBy(() -> retriever(client, publisher).search(request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RAG_RETRIEVAL_INDEX_UNAVAILABLE);
        assertThat(client.calls).isZero();

        Fixture fixture = fixture(List.of(document(
                "first", "software", "平台说明", "软件平台说明。", vector(1.0f, 0.0f))));
        var publication = publisher.publish(
                fixture.chunking(), fixture.embeddings(), fixture.documents());
        Files.writeString(
                publication.indexDirectory().resolve(RagLuceneIndexPublisher.MANIFEST_FILE),
                "{}", StandardCharsets.UTF_8);

        assertThatThrownBy(() -> retriever(client, publisher).search(request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RAG_RETRIEVAL_INDEX_INVALID);
        assertThat(client.calls).isZero();
    }

    @Test
    void eachSearchUsesTheVersionReferencedByCurrentAtItsStart() {
        RagLuceneIndexPublisher publisher = publisher();
        Fixture oldFixture = fixture(List.of(document(
                "old", "software", "遗留方案", "遗留恢复说明。", vector(1.0f, 0.0f))));
        var oldPublication = publisher.publish(
                oldFixture.chunking(), oldFixture.embeddings(), oldFixture.documents());
        RagVectorRetriever retriever = retriever(
                client(MODEL, MODEL, QUERY_VECTOR), publisher);

        var oldResult = retriever.search(
                new RagTextSearchRequest("恢复", List.of("software"), 10));
        Fixture newFixture = fixture(List.of(document(
                "new", "software", "全新方案", "全新回滚说明。", vector(1.0f, 0.0f))));
        var newPublication = publisher.publish(
                newFixture.chunking(), newFixture.embeddings(), newFixture.documents());
        var newResult = retriever.search(
                new RagTextSearchRequest("回滚", List.of("software"), 10));

        assertThat(oldResult.indexVersionId()).isEqualTo(oldPublication.manifest().versionId());
        assertThat(oldResult.hits()).extracting(hit -> hit.chunkId())
                .containsExactly("chunk-old");
        assertThat(newResult.indexVersionId()).isEqualTo(newPublication.manifest().versionId());
        assertThat(newResult.hits()).extracting(hit -> hit.chunkId())
                .containsExactly("chunk-new");
        assertThat(Files.isDirectory(oldPublication.indexDirectory())).isTrue();
    }

    private void assertModelMismatch(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
        assertThatThrownBy(callable)
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RAG_RETRIEVAL_MODEL_MISMATCH);
    }

    private RagLuceneIndexPublisher publisher() {
        RagIndexProperties properties = new RagIndexProperties();
        properties.setRootDirectory(temporaryDirectory.resolve("index"));
        return new RagLuceneIndexPublisher(properties, objectMapper);
    }

    private RagVectorRetriever retriever(CapturingEmbeddingClient client,
                                         RagLuceneIndexPublisher publisher) {
        return new RagVectorRetriever(client, publisher, objectMapper);
    }

    private CapturingEmbeddingClient client(RagEmbeddingModel declaredModel,
                                            RagEmbeddingModel resultModel,
                                            float[] queryVector) {
        return new CapturingEmbeddingClient(declaredModel, resultModel, queryVector);
    }

    private float[] vector(float first, float second) {
        return new float[]{first, second, 0.0f, 0.0f};
    }

    private TestDocument document(String suffix,
                                  String workspaceKey,
                                  String name,
                                  String text,
                                  float[] embedding) {
        RagDocumentSource source = source(suffix, workspaceKey, name);
        return document(suffix, source, List.of(source), text, embedding);
    }

    private TestDocument document(String suffix,
                                  RagDocumentSource primarySource,
                                  List<RagDocumentSource> sources,
                                  String text,
                                  float[] embedding) {
        RagCanonicalDocument canonical = new RagCanonicalDocument(
                "doc-" + suffix, text, "content-hash-" + suffix,
                primarySource, sources);
        RagTextChunk chunk = new RagTextChunk(
                "chunk-" + suffix, canonical.documentId(), 0, "section-" + suffix,
                0, List.of(primarySource.docName()), 0, text.length(), text,
                "Heading path: " + primarySource.docName() + "\n\n" + text, 20,
                List.of("block-" + suffix), List.of(), 0, List.of());
        return new TestDocument(canonical, chunk, embedding);
    }

    private RagDocumentSource source(String suffix, String workspaceKey, String name) {
        return new RagDocumentSource(
                workspaceKey, workspaceKey + "知识库", "uuid-" + suffix, name, name,
                false, null, 0, List.of(), temporaryDirectory.resolve("source-" + suffix),
                "source-hash-" + suffix);
    }

    private Fixture fixture(List<TestDocument> testDocuments) {
        List<RagCanonicalDocument> documents = testDocuments.stream()
                .map(TestDocument::document).toList();
        List<RagTextChunk> chunks = testDocuments.stream().map(TestDocument::chunk).toList();
        RagChunkingResult chunking = new RagChunkingResult(
                chunks, List.of(), List.of(), documents.size(), documents.size(),
                documents.size(), documents.size());
        List<RagChunkEmbedding> embeddings = new ArrayList<>();
        for (int index = 0; index < testDocuments.size(); index++) {
            embeddings.add(new RagChunkEmbedding(
                    chunks.get(index).chunkId(), index, testDocuments.get(index).embedding()));
        }
        RagChunkEmbeddingResult embeddingResult = new RagChunkEmbeddingResult(
                MODEL, embeddings, List.of(), List.of(), null, chunks.size(), 1, 1,
                chunks.size() * 20L, Duration.ZERO, true);
        return new Fixture(documents, chunking, embeddingResult);
    }

    private static final class CapturingEmbeddingClient implements RagEmbeddingClient {
        private final RagEmbeddingModel declaredModel;
        private final RagEmbeddingModel resultModel;
        private final float[] queryVector;
        private int calls;
        private List<String> lastInputs = List.of();
        private RagEmbeddingInputType lastInputType;
        private RagEmbeddingInputType resultInputType;
        private BusinessException failure;

        private CapturingEmbeddingClient(RagEmbeddingModel declaredModel,
                                         RagEmbeddingModel resultModel,
                                         float[] queryVector) {
            this.declaredModel = declaredModel;
            this.resultModel = resultModel;
            this.queryVector = queryVector.clone();
        }

        @Override
        public RagEmbeddingModel model() {
            return declaredModel;
        }

        @Override
        public int maxBatchSize() {
            return 8;
        }

        @Override
        public RagEmbeddingResult embed(List<String> inputs,
                                        RagEmbeddingInputType inputType) {
            calls++;
            lastInputs = List.copyOf(inputs);
            lastInputType = inputType;
            if (failure != null) {
                throw failure;
            }
            return new RagEmbeddingResult(
                    resultModel,
                    resultInputType == null ? inputType : resultInputType,
                    List.of(new RagEmbeddingVector(0, queryVector)),
                    1,
                    7,
                    Duration.ofMillis(2));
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

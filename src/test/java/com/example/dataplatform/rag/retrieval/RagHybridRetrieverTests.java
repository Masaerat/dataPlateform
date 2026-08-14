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
import com.example.dataplatform.rag.domain.internal.RagHybridSearchHit;
import com.example.dataplatform.rag.domain.internal.RagHybridSearchOptions;
import com.example.dataplatform.rag.domain.internal.RagIndexedSource;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;
import com.example.dataplatform.rag.domain.internal.RagTextSearchHit;
import com.example.dataplatform.rag.domain.internal.RagTextSearchRequest;
import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagHybridRetrieverTests {
    private static final RagEmbeddingModel MODEL = new RagEmbeddingModel(
            RagEmbeddingProviderType.OLLAMA, "bge-m3", 4);
    private static final float[] QUERY_VECTOR = {1.0f, 0.0f, 0.0f, 0.0f};

    @TempDir
    Path temporaryDirectory;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void appliesExactRrfWithoutUsingRawScoreMagnitudeAndKeepsSingleRouteHits() {
        RagHybridRetriever retriever = retriever(
                new FixedEmbeddingClient(MODEL, QUERY_VECTOR), publisher());
        List<RagTextSearchHit> bm25Hits = List.of(
                hit(1, 10_000.0f, "bm25-only"),
                hit(2, 0.001f, "shared"));
        List<RagTextSearchHit> vectorHits = List.of(
                hit(1, 0.001f, "shared"),
                hit(2, 10_000.0f, "vector-only"));

        var hits = retriever.fuse(bm25Hits, vectorHits, 3, 60);

        assertThat(hits).extracting(result -> result.chunk().chunkId())
                .containsExactly("chunk-shared", "chunk-bm25-only", "chunk-vector-only");
        assertThat(hits.getFirst().rrfScore())
                .isEqualTo(1.0d / 62.0d + 1.0d / 61.0d);
        assertThat(hits.getFirst().bm25Rank()).isEqualTo(2);
        assertThat(hits.getFirst().vectorRank()).isEqualTo(1);
        assertThat(hits.get(1).vectorRank()).isNull();
        assertThat(hits.get(2).bm25Rank()).isNull();
    }

    @Test
    void usesStableTieBreakingAndAppliesFinalTopK() {
        RagHybridRetriever retriever = retriever(
                new FixedEmbeddingClient(MODEL, QUERY_VECTOR), publisher());
        List<RagTextSearchHit> bm25Hits = List.of(
                hit(1, 2.0f, "a"),
                hit(2, 1.0f, "b"));
        List<RagTextSearchHit> vectorHits = List.of(
                hit(1, 2.0f, "b"),
                hit(2, 1.0f, "a"));

        var first = retriever.fuse(bm25Hits, vectorHits, 1, 60);
        var second = retriever.fuse(bm25Hits, vectorHits, 1, 60);

        assertThat(first).hasSize(1);
        assertThat(first.getFirst().chunk().chunkId()).isEqualTo("chunk-a");
        assertThat(second).isEqualTo(first);
    }

    @Test
    void prefersMoreContributingRoutesWhenRrfScoresTie() {
        RagHybridRetriever retriever = retriever(
                new FixedEmbeddingClient(MODEL, QUERY_VECTOR), publisher());
        List<RagTextSearchHit> bm25Hits = new ArrayList<>();
        List<RagTextSearchHit> vectorHits = new ArrayList<>();
        bm25Hits.add(hit(1, 100.0f, "bm25-rank-one"));
        vectorHits.add(hit(1, 100.0f, "vector-rank-one"));
        for (int rank = 2; rank < 62; rank++) {
            bm25Hits.add(hit(rank, 100.0f - rank, "bm25-filler-" + rank));
            vectorHits.add(hit(rank, 100.0f - rank, "vector-filler-" + rank));
        }
        bm25Hits.add(hit(62, 1.0f, "shared-rank-sixty-two"));
        vectorHits.add(hit(62, 1.0f, "shared-rank-sixty-two"));

        var hits = retriever.fuse(bm25Hits, vectorHits, 100, 60);

        assertThat(hits.getFirst().chunk().chunkId())
                .isEqualTo("chunk-shared-rank-sixty-two");
        assertThat(hits.getFirst().rrfScore()).isEqualTo(1.0d / 61.0d);
        assertThat(hits.get(1).rrfScore()).isEqualTo(hits.getFirst().rrfScore());
        assertThat(hits.getFirst().bm25Rank()).isEqualTo(62);
        assertThat(hits.getFirst().vectorRank()).isEqualTo(62);
    }

    @Test
    void prefersBestRouteRankBeforeChunkIdWhenRrfAndRouteCountTie() {
        RagHybridRetriever retriever = retriever(
                new FixedEmbeddingClient(MODEL, QUERY_VECTOR), publisher());
        List<RagTextSearchHit> bm25Hits = new ArrayList<>();
        List<RagTextSearchHit> vectorHits = new ArrayList<>();
        for (int rank = 1; rank <= 10; rank++) {
            String suffix = rank == 3 ? "z-best-rank"
                    : rank == 10 ? "a-worse-rank" : "bm25-rank-" + rank;
            bm25Hits.add(hit(rank, 100.0f - rank, suffix));
        }
        for (int rank = 1; rank <= 45; rank++) {
            String suffix = rank == 30 ? "a-worse-rank"
                    : rank == 45 ? "z-best-rank" : "vector-rank-" + rank;
            vectorHits.add(hit(rank, 100.0f - rank, suffix));
        }

        var hits = retriever.fuse(bm25Hits, vectorHits, 55, 60);
        int bestRankIndex = indexOf(hits, "chunk-z-best-rank");
        int worseRankIndex = indexOf(hits, "chunk-a-worse-rank");

        assertThat(hits.get(bestRankIndex).rrfScore())
                .isEqualTo(hits.get(worseRankIndex).rrfScore());
        assertThat(bestRankIndex).isLessThan(worseRankIndex);
        assertThat(hits.get(bestRankIndex).chunk().chunkId())
                .isGreaterThan(hits.get(worseRankIndex).chunk().chunkId());
    }

    @Test
    void searchesBothRoutesInSelectedWorkspaceAndExposesDiagnostics() {
        RagDocumentSource primary = source("shared", "software", "数据库恢复");
        RagDocumentSource secondary = source("shared-copy", "archive", "归档恢复");
        Fixture fixture = fixture(List.of(
                document("shared", primary, List.of(primary, secondary),
                        "数据库备份恢复操作指南。", vector(1.0f, 0.0f)),
                document("daily", "software", "日常巡检",
                        "软件平台日常巡检说明。", vector(0.0f, 1.0f)),
                document("product", "product", "产品路线图",
                        "数据库产品路线图。", vector(0.9f, 0.1f))));
        RagLuceneIndexPublisher publisher = publisher();
        publisher.publish(fixture.chunking(), fixture.embeddings(), fixture.documents());
        FixedEmbeddingClient client = new FixedEmbeddingClient(MODEL, QUERY_VECTOR);

        var trace = retriever(client, publisher).searchWithTrace(
                new RagTextSearchRequest("数据库恢复", List.of("archive"), 1));
        var result = trace.hybridResult();

        assertThat(result.hits()).hasSize(1);
        assertThat(result.hits().getFirst().chunk().chunkId()).isEqualTo("chunk-shared");
        assertThat(result.hits().getFirst().bm25Rank()).isEqualTo(1);
        assertThat(result.hits().getFirst().vectorRank()).isEqualTo(1);
        assertThat(result.hits().getFirst().chunk().sources())
                .anySatisfy(source -> assertThat(source.workspaceKey()).isEqualTo("archive"));
        assertThat(result.bm25CandidateCount()).isEqualTo(1);
        assertThat(result.vectorCandidateCount()).isEqualTo(1);
        assertThat(result.queryModel()).isEqualTo(MODEL);
        assertThat(result.queryPromptTokenCount()).isEqualTo(7);
        assertThat(result.options()).isEqualTo(new RagHybridSearchOptions(100, 100, 60));
        assertThat(trace.bm25Result().indexVersionId()).isEqualTo(result.indexVersionId());
        assertThat(trace.vectorResult().indexVersionId()).isEqualTo(result.indexVersionId());
        assertThat(trace.bm25Result().request().topK()).isEqualTo(100);
        assertThat(trace.vectorResult().request().topK()).isEqualTo(100);
        assertThat(client.calls).isEqualTo(1);
        assertThat(client.lastInputType).isEqualTo(RagEmbeddingInputType.QUERY);
    }

    @Test
    void recoversPunctuationOnlyQueryThroughVectorRoute() {
        Fixture fixture = fixture(List.of(
                document("recovery", "software", "数据库恢复",
                        "数据库备份恢复操作指南。", vector(1.0f, 0.0f)),
                document("daily", "software", "日常巡检",
                        "软件平台日常巡检说明。", vector(0.0f, 1.0f))));
        RagLuceneIndexPublisher publisher = publisher();
        publisher.publish(fixture.chunking(), fixture.embeddings(), fixture.documents());

        var result = retriever(
                new FixedEmbeddingClient(MODEL, QUERY_VECTOR), publisher).search(
                new RagTextSearchRequest("。！？", List.of("software"), 2),
                new RagHybridSearchOptions(2, 2, 60));

        assertThat(result.bm25CandidateCount()).isZero();
        assertThat(result.vectorCandidateCount()).isEqualTo(2);
        assertThat(result.hits()).hasSize(2).allSatisfy(hit -> {
            assertThat(hit.bm25Rank()).isNull();
            assertThat(hit.bm25Score()).isNull();
            assertThat(hit.vectorRank()).isNotNull();
            assertThat(hit.vectorScore()).isNotNull();
        });
        assertThat(result.hits().getFirst().chunk().chunkId())
                .isEqualTo("chunk-recovery");
    }

    @Test
    void rejectsInvalidOptionsAndPreservesRouteFailure() {
        assertInputFailure(() -> new RagHybridSearchOptions(0, 10, 60));
        assertInputFailure(() -> new RagHybridSearchOptions(10, 101, 60));
        assertInputFailure(() -> new RagHybridSearchOptions(10, 10, 0));

        Fixture fixture = fixture(List.of(document(
                "first", "software", "平台说明", "软件平台说明。", QUERY_VECTOR)));
        RagLuceneIndexPublisher publisher = publisher();
        publisher.publish(fixture.chunking(), fixture.embeddings(), fixture.documents());
        RagHybridRetriever retriever = retriever(
                new FixedEmbeddingClient(MODEL, QUERY_VECTOR), publisher);
        RagTextSearchRequest request = new RagTextSearchRequest(
                "平台", List.of("software"), 5);

        assertInputFailure(() -> retriever.search(
                request, new RagHybridSearchOptions(4, 5, 60)));
        assertInputFailure(() -> retriever.search(request, null));
        assertInputFailure(() -> retriever.search(null));

        RagEmbeddingModel mismatch = new RagEmbeddingModel(
                RagEmbeddingProviderType.OPENAI_COMPATIBLE, "other", 4);
        assertThatThrownBy(() -> retriever(
                new FixedEmbeddingClient(mismatch, QUERY_VECTOR), publisher).search(
                new RagTextSearchRequest("平台", List.of("software"), 1)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RAG_RETRIEVAL_MODEL_MISMATCH);
    }

    @Test
    void keepsOneSnapshotWhenCurrentSwitchesDuringQueryEmbedding() {
        RagLuceneIndexPublisher publisher = publisher();
        Fixture oldFixture = fixture(List.of(document(
                "old", "software", "遗留恢复", "遗留数据库恢复说明。", QUERY_VECTOR)));
        var oldPublication = publisher.publish(
                oldFixture.chunking(), oldFixture.embeddings(), oldFixture.documents());
        Fixture newFixture = fixture(List.of(document(
                "new", "software", "全新回滚", "全新系统回滚说明。", QUERY_VECTOR)));
        FixedEmbeddingClient client = new FixedEmbeddingClient(MODEL, QUERY_VECTOR);
        client.onEmbed = () -> publisher.publish(
                newFixture.chunking(), newFixture.embeddings(), newFixture.documents());

        var result = retriever(client, publisher).search(
                new RagTextSearchRequest("遗留恢复", List.of("software"), 1));

        assertThat(result.indexVersionId()).isEqualTo(oldPublication.manifest().versionId());
        assertThat(result.hits()).hasSize(1);
        assertThat(result.hits().getFirst().chunk().chunkId()).isEqualTo("chunk-old");
        assertThat(result.hits().getFirst().bm25Rank()).isEqualTo(1);
        assertThat(result.hits().getFirst().vectorRank()).isEqualTo(1);
        assertThat(publisher.currentIndexDirectory())
                .isNotEqualTo(oldPublication.indexDirectory());
    }

    private void assertInputFailure(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
        assertThatThrownBy(callable)
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RAG_RETRIEVAL_INPUT_INVALID);
    }

    private RagLuceneIndexPublisher publisher() {
        RagIndexProperties properties = new RagIndexProperties();
        properties.setRootDirectory(temporaryDirectory.resolve("index"));
        return new RagLuceneIndexPublisher(properties, objectMapper);
    }

    private RagHybridRetriever retriever(RagEmbeddingClient client,
                                         RagLuceneIndexPublisher publisher) {
        return new RagHybridRetriever(client, publisher, objectMapper);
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

    private RagTextSearchHit hit(int rank, float score, String suffix) {
        RagIndexedSource source = new RagIndexedSource(
                "software", "软件知识库", "uuid-" + suffix, suffix, suffix,
                false, null, 0, List.of(),
                temporaryDirectory.resolve("source-" + suffix).toString(),
                "source-hash-" + suffix);
        return new RagTextSearchHit(
                rank, score, "chunk-" + suffix, "doc-" + suffix, 0,
                "section-" + suffix, 0, List.of(suffix), 0, suffix.length(),
                10, suffix, "content-hash-" + suffix, source, List.of(source));
    }

    private int indexOf(List<RagHybridSearchHit> hits,
                        String chunkId) {
        for (int index = 0; index < hits.size(); index++) {
            if (hits.get(index).chunk().chunkId().equals(chunkId)) {
                return index;
            }
        }
        throw new AssertionError("Missing hybrid hit " + chunkId);
    }

    private static final class FixedEmbeddingClient implements RagEmbeddingClient {
        private final RagEmbeddingModel model;
        private final float[] queryVector;
        private int calls;
        private RagEmbeddingInputType lastInputType;
        private Runnable onEmbed;

        private FixedEmbeddingClient(RagEmbeddingModel model, float[] queryVector) {
            this.model = model;
            this.queryVector = queryVector.clone();
        }

        @Override
        public RagEmbeddingModel model() {
            return model;
        }

        @Override
        public int maxBatchSize() {
            return 8;
        }

        @Override
        public RagEmbeddingResult embed(List<String> inputs,
                                        RagEmbeddingInputType inputType) {
            calls++;
            lastInputType = inputType;
            Runnable action = onEmbed;
            onEmbed = null;
            if (action != null) {
                action.run();
            }
            return new RagEmbeddingResult(
                    model, inputType,
                    List.of(new RagEmbeddingVector(0, queryVector)),
                    inputs.size(), 7, Duration.ofMillis(2));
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

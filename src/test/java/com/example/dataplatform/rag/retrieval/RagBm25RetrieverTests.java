package com.example.dataplatform.rag.retrieval;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.RagIndexProperties;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import com.example.dataplatform.rag.domain.internal.RagCanonicalDocument;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbedding;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagChunkingResult;
import com.example.dataplatform.rag.domain.internal.RagDocumentSource;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingModel;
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

class RagBm25RetrieverTests {
    private static final RagEmbeddingModel MODEL = new RagEmbeddingModel(
            RagEmbeddingProviderType.OLLAMA, "bge-m3", 4);

    @TempDir
    Path temporaryDirectory;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void retrievesRankedChineseTextWithStoredSourceMetadata() {
        Fixture fixture = fixture(List.of(
                document("recovery", "software", "软件知识库", "故障恢复指南",
                        "软件平台故障恢复指南。数据库备份与恢复流程。"),
                document("daily", "software", "软件知识库", "日常说明",
                        "软件平台日常巡检说明。"),
                document("roadmap", "product", "产品知识库", "产品路线图",
                        "产品平台迭代计划与路线图。")
        ));
        RagLuceneIndexPublisher publisher = publisher();
        publisher.publish(fixture.chunking(), fixture.embeddings(), fixture.documents());

        var result = retriever(publisher).search(
                new RagTextSearchRequest("故障恢复", List.of("software"), 10));

        assertThat(result.hits()).isNotEmpty();
        assertThat(result.hits().getFirst().documentId()).isEqualTo("doc-recovery");
        assertThat(result.hits().getFirst().rawMarkdown()).contains("数据库备份与恢复");
        assertThat(result.hits().getFirst().headingPath()).containsExactly("故障恢复指南");
        assertThat(result.hits().getFirst().primarySource().workspaceKey())
                .isEqualTo("software");
        assertThat(result.hits().getFirst().sources()).hasSize(1);
        assertThat(result.hits()).extracting(hit -> hit.rank())
                .containsExactlyElementsOf(java.util.stream.IntStream
                        .rangeClosed(1, result.hits().size()).boxed().toList());
    }

    @Test
    void filtersOneOrMoreWorkspacesAndHonorsTopK() {
        Fixture fixture = fixture(List.of(
                document("software", "software", "软件知识库", "软件平台",
                        "平台发布流程和软件回滚方案。"),
                document("product", "product", "产品知识库", "产品平台",
                        "平台产品计划和客户路线图。"),
                document("other", "other", "其他知识库", "其他平台",
                        "平台设备维护手册。")
        ));
        RagLuceneIndexPublisher publisher = publisher();
        publisher.publish(fixture.chunking(), fixture.embeddings(), fixture.documents());
        RagBm25Retriever retriever = retriever(publisher);

        var softwareOnly = retriever.search(
                new RagTextSearchRequest("平台", List.of("software"), 10));
        var selected = retriever.search(
                new RagTextSearchRequest("平台", List.of("software", "product"), 1));

        assertThat(softwareOnly.hits()).extracting(hit -> hit.primarySource().workspaceKey())
                .containsExactly("software");
        assertThat(selected.hits()).hasSize(1);
        assertThat(selected.hits().getFirst().primarySource().workspaceKey())
                .isIn("software", "product");
    }

    @Test
    void returnsStableResultsAndEmptyListWhenQueryHasNoAnalyzedTerms() {
        Fixture fixture = fixture(List.of(
                document("first", "software", "软件知识库", "平台一",
                        "软件平台发布说明。"),
                document("second", "software", "软件知识库", "平台二",
                        "软件平台测试说明。")
        ));
        RagLuceneIndexPublisher publisher = publisher();
        publisher.publish(fixture.chunking(), fixture.embeddings(), fixture.documents());
        RagBm25Retriever retriever = retriever(publisher);
        RagTextSearchRequest request = new RagTextSearchRequest(
                "软件平台", List.of("software"), 10);

        var first = retriever.search(request);
        var second = retriever.search(request);
        var punctuation = retriever.search(
                new RagTextSearchRequest("。！？", List.of("software"), 10));

        assertThat(second.hits()).isEqualTo(first.hits());
        assertThat(punctuation.hits()).isEmpty();
    }

    @Test
    void rejectsInvalidRequestsWithPublicErrorCode() {
        assertInputFailure(() -> new RagTextSearchRequest(" ", List.of("software"), 10));
        assertInputFailure(() -> new RagTextSearchRequest("query", List.of(), 10));
        assertInputFailure(() -> new RagTextSearchRequest("query", List.of(" "), 10));
        assertInputFailure(() -> new RagTextSearchRequest("query", List.of("software"), 0));
        assertInputFailure(() -> new RagTextSearchRequest(
                "query", List.of("software"), RagTextSearchRequest.MAX_TOP_K + 1));
        assertThat(new RagTextSearchRequest(
                " query ", List.of(" software ", "software"), 1).workspaceKeys())
                .containsExactly("software");
    }

    @Test
    void reportsUnavailableAndInvalidCurrentIndexes() throws Exception {
        RagLuceneIndexPublisher publisher = publisher();
        assertThatThrownBy(() -> retriever(publisher).search(
                new RagTextSearchRequest("平台", List.of("software"), 10)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RAG_RETRIEVAL_INDEX_UNAVAILABLE);

        Fixture fixture = fixture(List.of(document(
                "first", "software", "软件知识库", "平台", "软件平台说明。")));
        var publication = publisher.publish(
                fixture.chunking(), fixture.embeddings(), fixture.documents());
        Files.writeString(
                publication.indexDirectory().resolve(RagLuceneIndexPublisher.MANIFEST_FILE),
                "{}", StandardCharsets.UTF_8);

        assertThatThrownBy(() -> retriever(publisher).search(
                new RagTextSearchRequest("平台", List.of("software"), 10)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RAG_RETRIEVAL_INDEX_INVALID);
    }

    @Test
    void eachSearchUsesTheVersionReferencedByCurrentAtItsStart() {
        RagLuceneIndexPublisher publisher = publisher();
        Fixture oldFixture = fixture(List.of(document(
                "old", "software", "软件知识库", "遗留方案", "遗留方案发布说明。")));
        var oldPublication = publisher.publish(
                oldFixture.chunking(), oldFixture.embeddings(), oldFixture.documents());
        RagBm25Retriever retriever = retriever(publisher);

        var oldResult = retriever.search(
                new RagTextSearchRequest("遗留方案", List.of("software"), 10));
        Fixture newFixture = fixture(List.of(document(
                "new", "software", "软件知识库", "全新回滚", "全新回滚操作说明。")));
        var newPublication = publisher.publish(
                newFixture.chunking(), newFixture.embeddings(), newFixture.documents());
        var newResult = retriever.search(
                new RagTextSearchRequest("全新回滚", List.of("software"), 10));
        var oldQueryAfterSwitch = retriever.search(
                new RagTextSearchRequest("遗留方案", List.of("software"), 10));

        assertThat(oldResult.indexVersionId()).isEqualTo(oldPublication.manifest().versionId());
        assertThat(oldResult.hits()).hasSize(1);
        assertThat(newResult.indexVersionId()).isEqualTo(newPublication.manifest().versionId());
        assertThat(newResult.hits()).hasSize(1);
        assertThat(oldQueryAfterSwitch.hits()).isEmpty();
        assertThat(Files.isDirectory(oldPublication.indexDirectory())).isTrue();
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

    private RagBm25Retriever retriever(RagLuceneIndexPublisher publisher) {
        return new RagBm25Retriever(publisher, objectMapper);
    }

    private TestDocument document(String suffix,
                                  String workspaceKey,
                                  String workspaceName,
                                  String name,
                                  String text) {
        RagDocumentSource source = new RagDocumentSource(
                workspaceKey, workspaceName, "uuid-" + suffix, name, name,
                false, null, 0, List.of(), temporaryDirectory.resolve("source-" + suffix),
                "source-hash-" + suffix);
        RagCanonicalDocument canonical = new RagCanonicalDocument(
                "doc-" + suffix, text, "content-hash-" + suffix, source, List.of(source));
        RagTextChunk chunk = new RagTextChunk(
                "chunk-" + suffix, canonical.documentId(), 0, "section-" + suffix,
                0, List.of(name), 0, text.length(), text,
                "Heading path: " + name + "\n\n" + text, 20,
                List.of("block-" + suffix), List.of(), 0, List.of());
        return new TestDocument(canonical, chunk);
    }

    private Fixture fixture(List<TestDocument> testDocuments) {
        List<RagCanonicalDocument> documents = testDocuments.stream()
                .map(TestDocument::document).toList();
        List<RagTextChunk> chunks = testDocuments.stream().map(TestDocument::chunk).toList();
        RagChunkingResult chunking = new RagChunkingResult(
                chunks, List.of(), List.of(), documents.size(), documents.size(),
                documents.size(), documents.size());
        List<RagChunkEmbedding> embeddings = new ArrayList<>();
        for (int index = 0; index < chunks.size(); index++) {
            embeddings.add(new RagChunkEmbedding(
                    chunks.get(index).chunkId(), index,
                    new float[]{index + 1, index + 2, index + 3, index + 4}));
        }
        RagChunkEmbeddingResult embeddingResult = new RagChunkEmbeddingResult(
                MODEL, embeddings, List.of(), List.of(), null, chunks.size(), 1, 1,
                chunks.size() * 20L, Duration.ZERO, true);
        return new Fixture(documents, chunking, embeddingResult);
    }

    private record TestDocument(RagCanonicalDocument document, RagTextChunk chunk) {
    }

    private record Fixture(
            List<RagCanonicalDocument> documents,
            RagChunkingResult chunking,
            RagChunkEmbeddingResult embeddings
    ) {
    }
}

package com.example.dataplatform.rag.index;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.RagIndexProperties;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import com.example.dataplatform.rag.domain.internal.RagCanonicalDocument;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbedding;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagChunkingResult;
import com.example.dataplatform.rag.domain.internal.RagDocumentSource;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingBatchFailure;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingModel;
import com.example.dataplatform.rag.domain.internal.RagOversizedBlock;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;
import com.example.dataplatform.rag.domain.enums.RagMarkdownBlockType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.FSDirectory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagLuceneIndexPublisherTests {
    private static final RagEmbeddingModel MODEL = new RagEmbeddingModel(
            RagEmbeddingProviderType.OLLAMA, "bge-m3", 4);
    private final ObjectMapper objectMapper = new ObjectMapper();

    @TempDir
    Path temporaryDirectory;

    @Test
    void publishesReopenableTextVectorAndSourceIndex() throws Exception {
        Fixture fixture = fixture("first", "软件知识库");
        RagLuceneIndexPublisher publisher = publisher(Instant.parse("2026-08-13T09:00:00Z"));

        var publication = publisher.publish(
                fixture.chunkingResult(), fixture.embeddingResult(), fixture.documents());

        assertThat(publication.indexDirectory()).isEqualTo(publisher.currentIndexDirectory());
        assertThat(Files.readString(publication.currentPointer(), StandardCharsets.UTF_8).trim())
                .isEqualTo(publication.manifest().versionId());
        assertThat(Files.isRegularFile(publication.indexDirectory()
                .resolve(RagLuceneIndexPublisher.MANIFEST_FILE))).isTrue();
        try (FSDirectory directory = FSDirectory.open(publication.indexDirectory());
             DirectoryReader reader = DirectoryReader.open(directory)) {
            assertThat(reader.numDocs()).isEqualTo(2);
            assertThat(reader.leaves()).allSatisfy(leaf -> {
                var vectors = leaf.reader().getFloatVectorValues(
                        RagLuceneDocumentFactory.EMBEDDING_VECTOR);
                assertThat(vectors.dimension()).isEqualTo(4);
                assertThat(vectors.size()).isPositive();
            });

            IndexSearcher searcher = new IndexSearcher(reader);
            var workspaceHits = searcher.search(new TermQuery(new Term(
                    RagLuceneDocumentFactory.WORKSPACE_KEY, "software")), 10);
            assertThat(workspaceHits.totalHits.value()).isEqualTo(2);
            var stored = searcher.storedFields().document(workspaceHits.scoreDocs[0].doc);
            assertThat(stored.get(RagLuceneDocumentFactory.RAW_MARKDOWN)).contains("知识检索");
            assertThat(stored.get(RagLuceneDocumentFactory.SOURCES_JSON)).contains("软件知识库");
        }

        try (SmartChineseAnalyzer analyzer = new SmartChineseAnalyzer();
             var tokens = analyzer.tokenStream("text", "软件平台支持知识检索")) {
            tokens.reset();
            int tokenCount = 0;
            while (tokens.incrementToken()) {
                tokenCount++;
            }
            tokens.end();
            assertThat(tokenCount).isGreaterThan(1);
        }
    }

    @Test
    void publishesSecondVersionBySwitchingCurrentAndKeepsFirstVersion() throws Exception {
        Fixture first = fixture("first", "软件知识库");
        Fixture second = fixture("second", "产品知识库");
        var firstPublication = publisher(Instant.parse("2026-08-13T09:00:00Z"))
                .publish(first.chunkingResult(), first.embeddingResult(), first.documents());

        var secondPublication = publisher(Instant.parse("2026-08-13T09:01:00Z"))
                .publish(second.chunkingResult(), second.embeddingResult(), second.documents());

        assertThat(secondPublication.manifest().versionId())
                .isNotEqualTo(firstPublication.manifest().versionId());
        assertThat(Files.isDirectory(firstPublication.indexDirectory())).isTrue();
        assertThat(Files.isDirectory(secondPublication.indexDirectory())).isTrue();
        assertThat(Files.readString(secondPublication.currentPointer()).trim())
                .isEqualTo(secondPublication.manifest().versionId());
        assertThat(publisher(Instant.parse("2026-08-13T09:02:00Z")).currentIndexDirectory())
                .isEqualTo(secondPublication.indexDirectory());
    }

    @Test
    void rejectsIncompleteEmbeddingBeforeCreatingIndexRoot() {
        Fixture fixture = fixture("first", "软件知识库");
        RagChunkEmbeddingResult incomplete = new RagChunkEmbeddingResult(
                MODEL, List.of(), List.of(), List.of(),
                new RagEmbeddingBatchFailure(0, 0, List.of("chunk-first-0"),
                        ErrorCode.RAG_EMBEDDING_REQUEST_FAILED, "provider failed"),
                2, 1, 0, 0, Duration.ZERO, false);

        assertThatThrownBy(() -> publisher(Instant.parse("2026-08-13T09:00:00Z"))
                .publish(fixture.chunkingResult(), incomplete, fixture.documents()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RAG_INDEX_INPUT_INVALID);
        assertThat(Files.exists(temporaryDirectory.resolve("index"))).isFalse();
    }

    @Test
    void invalidSecondPublicationLeavesCurrentVersionUnchanged() throws Exception {
        Fixture fixture = fixture("first", "软件知识库");
        RagLuceneIndexPublisher firstPublisher = publisher(Instant.parse("2026-08-13T09:00:00Z"));
        var first = firstPublisher.publish(
                fixture.chunkingResult(), fixture.embeddingResult(), fixture.documents());
        RagChunkEmbeddingResult mismatched = new RagChunkEmbeddingResult(
                MODEL,
                List.of(
                        new RagChunkEmbedding("wrong-id", 0, vector(1)),
                        new RagChunkEmbedding("chunk-first-1", 1, vector(2))),
                List.of(), List.of(), null, 2, 1, 1, 10, Duration.ofMillis(1), true);

        assertThatThrownBy(() -> publisher(Instant.parse("2026-08-13T09:01:00Z"))
                .publish(fixture.chunkingResult(), mismatched, fixture.documents()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RAG_INDEX_INPUT_INVALID);
        assertThat(Files.readString(first.currentPointer()).trim())
                .isEqualTo(first.manifest().versionId());
        assertThat(firstPublisher.currentIndexDirectory()).isEqualTo(first.indexDirectory());
        try (var versions = Files.list(temporaryDirectory.resolve("index")
                .resolve(RagLuceneIndexPublisher.VERSIONS_DIRECTORY))) {
            assertThat(versions).hasSize(1);
        }
    }

    @Test
    void rejectsChunkWithoutCanonicalSourceMetadata() {
        Fixture fixture = fixture("first", "软件知识库");

        assertThatThrownBy(() -> publisher(Instant.parse("2026-08-13T09:00:00Z"))
                .publish(fixture.chunkingResult(), fixture.embeddingResult(), List.of()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RAG_INDEX_INPUT_INVALID);
    }

    @Test
    void rejectsUpstreamChunkingDiagnosticsBeforeCreatingIndexRoot() {
        Fixture fixture = fixture("first", "软件知识库");
        RagTextChunk firstChunk = fixture.chunkingResult().chunks().getFirst();
        RagOversizedBlock oversizedBlock = new RagOversizedBlock(
                firstChunk.documentId(), firstChunk.sectionId(), firstChunk.sectionIndex(),
                "oversized-block", RagMarkdownBlockType.PARAGRAPH, firstChunk.headingPath(),
                firstChunk.startOffset(), firstChunk.endOffset(), firstChunk.rawMarkdown(),
                769, 768);
        RagChunkingResult withDiagnostic = new RagChunkingResult(
                fixture.chunkingResult().chunks(), List.of(oversizedBlock), List.of(),
                fixture.chunkingResult().inputDocuments(),
                fixture.chunkingResult().chunkedDocuments(),
                fixture.chunkingResult().inputSections(), fixture.chunkingResult().inputBlocks());

        assertThatThrownBy(() -> publisher(Instant.parse("2026-08-13T09:00:00Z"))
                .publish(withDiagnostic, fixture.embeddingResult(), fixture.documents()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RAG_INDEX_INPUT_INVALID);
        assertThat(Files.exists(temporaryDirectory.resolve("index"))).isFalse();
    }

    private RagLuceneIndexPublisher publisher(Instant instant) {
        RagIndexProperties properties = new RagIndexProperties();
        properties.setRootDirectory(temporaryDirectory.resolve("index"));
        return new RagLuceneIndexPublisher(
                properties, objectMapper, Clock.fixed(instant, ZoneOffset.UTC));
    }

    private Fixture fixture(String suffix, String workspaceName) {
        RagDocumentSource source = new RagDocumentSource(
                "software", workspaceName, "uuid-" + suffix, "设计文档", "平台/设计文档",
                false, null, 0, List.of(), temporaryDirectory.resolve("source-" + suffix), "hash-source");
        RagCanonicalDocument canonical = new RagCanonicalDocument(
                "doc-" + suffix, "知识检索正文", "hash-" + suffix, source, List.of(source));
        List<RagTextChunk> chunks = List.of(
                chunk(suffix, 0, "软件平台支持知识检索"),
                chunk(suffix, 1, "向量索引保持来源信息")
        );
        RagChunkingResult chunking = new RagChunkingResult(
                chunks, List.of(), List.of(), 1, 1, 1, 2);
        RagChunkEmbeddingResult embeddings = new RagChunkEmbeddingResult(
                MODEL,
                List.of(
                        new RagChunkEmbedding(chunks.get(0).chunkId(), 0, vector(1)),
                        new RagChunkEmbedding(chunks.get(1).chunkId(), 1, vector(2))),
                List.of(), List.of(), null, 2, 1, 1, 10,
                Duration.ofMillis(1), true);
        return new Fixture(chunking, embeddings, List.of(canonical));
    }

    private RagTextChunk chunk(String suffix, int index, String text) {
        int start = index * 100;
        return new RagTextChunk(
                "chunk-" + suffix + "-" + index, "doc-" + suffix, index,
                "section-" + suffix, 0, List.of("设计"), start, start + text.length(),
                text, "Heading path: 设计\n\n" + text, 20,
                List.of("block-" + index), List.of(), 0, List.of());
    }

    private float[] vector(int seed) {
        return new float[]{seed, seed + 1, seed + 2, seed + 3};
    }

    private record Fixture(
            RagChunkingResult chunkingResult,
            RagChunkEmbeddingResult embeddingResult,
            List<RagCanonicalDocument> documents
    ) {
    }
}

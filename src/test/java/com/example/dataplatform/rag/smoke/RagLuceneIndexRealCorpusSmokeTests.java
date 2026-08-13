package com.example.dataplatform.rag.smoke;

import com.example.dataplatform.config.RagIndexProperties;
import com.example.dataplatform.config.RagTokenizationProperties;
import com.example.dataplatform.rag.component.BgeM3TokenCounter;
import com.example.dataplatform.rag.component.RagDocumentCanonicalizer;
import com.example.dataplatform.rag.component.RagMarkdownSegmenter;
import com.example.dataplatform.rag.component.RagSnapshotReader;
import com.example.dataplatform.rag.component.RagTextChunker;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import com.example.dataplatform.rag.domain.internal.RagCanonicalDocument;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbedding;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagChunkingOptions;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingModel;
import com.example.dataplatform.rag.domain.internal.RagIndexManifest;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;
import com.example.dataplatform.rag.index.RagLuceneDocumentFactory;
import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.FSDirectory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RagLuceneIndexRealCorpusSmokeTests {
    private static final int EXPECTED_DOCUMENTS = 378;
    private static final int EXPECTED_CHUNKS = 3_667;
    private static final int EXPECTED_SOURCES = 459;
    private static final int EMBEDDING_DIMENSIONS = 1_024;
    private static final int EMBEDDING_BATCH_SIZE = 8;

    @TempDir
    Path temporaryDirectory;

    @Test
    @EnabledIfSystemProperty(named = "rag.snapshot.root", matches = ".+")
    @EnabledIfSystemProperty(named = "rag.tokenization.tokenizer-path", matches = ".+")
    void publishesEntireConfiguredCorpusAsReopenableLuceneIndex() throws Exception {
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
            RagChunkEmbeddingResult embeddingResult = deterministicEmbeddings(chunkingResult.chunks());

            RagIndexProperties indexProperties = new RagIndexProperties();
            indexProperties.setRootDirectory(temporaryDirectory.resolve("rag-index"));
            RagLuceneIndexPublisher publisher = new RagLuceneIndexPublisher(
                    indexProperties, objectMapper);
            long startedAt = System.nanoTime();
            var publication = publisher.publish(
                    chunkingResult, embeddingResult, canonicalResult.documents());
            long durationMillis = Duration.ofNanos(System.nanoTime() - startedAt).toMillis();

            assertThat(chunkingResult.oversizedBlocks()).isEmpty();
            assertThat(chunkingResult.splitFailures()).isEmpty();
            assertThat(publication.indexDirectory()).isEqualTo(publisher.currentIndexDirectory());
            assertThat(Files.readString(publication.currentPointer()).trim())
                    .isEqualTo(publication.manifest().versionId());
            assertThat(publication.manifest().chunkCount()).isEqualTo(EXPECTED_CHUNKS);
            assertThat(publication.manifest().vectorCount()).isEqualTo(EXPECTED_CHUNKS);
            assertThat(publication.manifest().canonicalDocumentCount()).isEqualTo(EXPECTED_DOCUMENTS);
            assertThat(publication.manifest().sourceCount()).isEqualTo(EXPECTED_SOURCES);
            assertThat(publication.manifest().model().modelName()).isEqualTo("bge-m3");
            assertThat(publication.manifest().model().dimensions()).isEqualTo(EMBEDDING_DIMENSIONS);
            assertThat(publication.manifest().promptTokenCount())
                    .isEqualTo(chunkingResult.chunks().stream().mapToLong(RagTextChunk::tokenCount).sum());
            RagIndexManifest storedManifest = objectMapper.readValue(
                    publication.indexDirectory().resolve(RagLuceneIndexPublisher.MANIFEST_FILE).toFile(),
                    RagIndexManifest.class);
            assertThat(storedManifest).isEqualTo(publication.manifest());

            assertReopenableIndex(publication.indexDirectory(), canonicalResult.documents(),
                    chunkingResult.chunks());
            System.out.printf(
                    "RAG Lucene index smoke: documents=%d, sources=%d, chunks=%d, vectors=%d, "
                            + "dimensions=%d, durationMs=%d, indexDirectory=%s%n",
                    publication.manifest().canonicalDocumentCount(),
                    publication.manifest().sourceCount(), publication.manifest().chunkCount(),
                    publication.manifest().vectorCount(), publication.manifest().model().dimensions(),
                    durationMillis, publication.indexDirectory());
        }
    }

    private RagChunkEmbeddingResult deterministicEmbeddings(List<RagTextChunk> chunks) {
        RagEmbeddingModel model = new RagEmbeddingModel(
                RagEmbeddingProviderType.OLLAMA, "bge-m3", EMBEDDING_DIMENSIONS);
        List<RagChunkEmbedding> embeddings = java.util.stream.IntStream.range(0, chunks.size())
                .mapToObj(index -> new RagChunkEmbedding(
                        chunks.get(index).chunkId(), index, deterministicVector(chunks.get(index))))
                .toList();
        int batches = (chunks.size() + EMBEDDING_BATCH_SIZE - 1) / EMBEDDING_BATCH_SIZE;
        long promptTokens = chunks.stream().mapToLong(RagTextChunk::tokenCount).sum();
        return new RagChunkEmbeddingResult(
                model, embeddings, List.of(), List.of(), null, chunks.size(), batches, batches,
                promptTokens, Duration.ZERO, true);
    }

    private float[] deterministicVector(RagTextChunk chunk) {
        float[] vector = new float[EMBEDDING_DIMENSIONS];
        vector[Math.floorMod(chunk.chunkId().hashCode(), EMBEDDING_DIMENSIONS)] = 1.0f;
        return vector;
    }

    private void assertReopenableIndex(Path indexDirectory,
                                       List<RagCanonicalDocument> documents,
                                       List<RagTextChunk> chunks) throws Exception {
        Map<String, RagCanonicalDocument> documentsById = new HashMap<>();
        documents.forEach(document -> documentsById.put(document.documentId(), document));
        String workspaceKey = documents.getFirst().primarySource().workspaceKey();
        long expectedWorkspaceChunks = chunks.stream()
                .filter(chunk -> documentsById.get(chunk.documentId()).sources().stream()
                        .anyMatch(source -> source.workspaceKey().equals(workspaceKey)))
                .count();

        try (FSDirectory directory = FSDirectory.open(indexDirectory);
             DirectoryReader reader = DirectoryReader.open(directory)) {
            assertThat(reader.numDocs()).isEqualTo(EXPECTED_CHUNKS);
            int vectorCount = 0;
            for (var leaf : reader.leaves()) {
                var vectors = leaf.reader().getFloatVectorValues(
                        RagLuceneDocumentFactory.EMBEDDING_VECTOR);
                assertThat(vectors).isNotNull();
                assertThat(vectors.dimension()).isEqualTo(EMBEDDING_DIMENSIONS);
                vectorCount += vectors.size();
            }
            assertThat(vectorCount).isEqualTo(EXPECTED_CHUNKS);

            IndexSearcher searcher = new IndexSearcher(reader);
            var workspaceHits = searcher.search(new TermQuery(new Term(
                    RagLuceneDocumentFactory.WORKSPACE_KEY, workspaceKey)), EXPECTED_CHUNKS);
            assertThat(workspaceHits.totalHits.value()).isEqualTo(expectedWorkspaceChunks);
            assertThat(workspaceHits.scoreDocs).isNotEmpty();
            var stored = searcher.storedFields().document(workspaceHits.scoreDocs[0].doc);
            assertThat(stored.get(RagLuceneDocumentFactory.CHUNK_ID)).isNotBlank();
            assertThat(stored.get(RagLuceneDocumentFactory.RAW_MARKDOWN)).isNotBlank();
            assertThat(stored.get(RagLuceneDocumentFactory.SOURCES_JSON))
                    .contains(workspaceKey);
        }
    }
}

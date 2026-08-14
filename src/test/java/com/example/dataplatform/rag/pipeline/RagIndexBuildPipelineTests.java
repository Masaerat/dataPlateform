package com.example.dataplatform.rag.pipeline;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.RagIndexProperties;
import com.example.dataplatform.rag.client.RagEmbeddingClient;
import com.example.dataplatform.rag.component.RagTokenCounter;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingModel;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingVector;
import com.example.dataplatform.rag.domain.internal.RagTokenCount;
import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagIndexBuildPipelineTests {
    @TempDir
    Path temporaryDirectory;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void rejectsNullRootBeforeAccessingEmbeddingOrIndex() {
        RecordingEmbeddingClient client = new RecordingEmbeddingClient(false);

        assertThatThrownBy(() -> pipeline(client, new LengthTokenCounter(16)).build(null))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RAG_INDEX_PIPELINE_INPUT_INVALID))
                .hasMessageContaining("must not be null");
        assertThat(client.calls()).isZero();
        assertThat(publisher().currentIndexDirectory()).isNull();
    }

    @Test
    void buildsCompleteIndexAndReturnsConsistentReport() throws Exception {
        Path exported = temporaryDirectory.resolve("exported");
        String markdown = "# Database recovery\n\nRestore the latest backup before replaying logs.\n";
        writeDocument(exported, "workspace-a", "database", "uuid-a", "Database", markdown);
        writeDocument(exported, "workspace-b", "database-copy", "uuid-b", "Database copy", markdown);
        writeExclusion(exported.resolve("workspace-a"));
        RecordingEmbeddingClient client = new RecordingEmbeddingClient(false);
        RagLuceneIndexPublisher publisher = publisher();

        var report = pipeline(client, new LengthTokenCounter(16)).build(exported);

        assertThat(report.exportedRoot()).isEqualTo(exported.toAbsolutePath().normalize());
        assertThat(report.sourceDocuments()).isEqualTo(2);
        assertThat(report.sourceExclusions()).isOne();
        assertThat(report.canonicalDocuments()).isOne();
        assertThat(report.duplicateOccurrences()).isOne();
        assertThat(report.sourceCoverageFailures()).isZero();
        assertThat(report.snapshotIssues()).isZero();
        assertThat(report.chunks()).isPositive();
        assertThat(report.embeddings()).isEqualTo(report.chunks());
        assertThat(report.attemptedEmbeddingBatches())
                .isEqualTo(report.successfulEmbeddingBatches());
        assertThat(report.publication().manifest().sourceCount()).isEqualTo(2);
        assertThat(report.publication().indexDirectory())
                .isEqualTo(publisher.currentIndexDirectory());
        assertThat(Files.readString(report.publication().currentPointer()).trim())
                .isEqualTo(report.publication().manifest().versionId());
        assertThat(report.timings().total()).isGreaterThanOrEqualTo(Duration.ZERO);
        assertThat(client.calls()).isPositive();
    }

    @Test
    void rejectsCoverageFailuresBeforeEmbeddingAndKeepsCurrentVersion() throws Exception {
        Path healthy = temporaryDirectory.resolve("healthy");
        writeDocument(healthy, "workspace", "doc", "uuid-ok", "Healthy", "# Healthy\n\nContent\n");
        RagLuceneIndexPublisher publisher = publisher();
        RecordingEmbeddingClient successfulClient = new RecordingEmbeddingClient(false);
        pipeline(successfulClient, new LengthTokenCounter(16)).build(healthy);
        String currentBefore = current(publisher);

        Path incomplete = temporaryDirectory.resolve("coverage-failure");
        writeDocument(incomplete, "workspace", "doc", "uuid-ok", "Healthy", "# Healthy\n\nContent\n");
        writeCoverageFailure(incomplete.resolve("workspace"));
        RecordingEmbeddingClient unusedClient = new RecordingEmbeddingClient(false);

        assertThatThrownBy(() -> pipeline(unusedClient, new LengthTokenCounter(16)).build(incomplete))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RAG_INDEX_PIPELINE_INCOMPLETE))
                .hasMessageContaining("source coverage failures");
        assertThat(unusedClient.calls()).isZero();
        assertThat(current(publisher)).isEqualTo(currentBefore);
    }

    @Test
    void rejectsSnapshotIssuesBeforeEmbeddingAndKeepsCurrentVersion() throws Exception {
        Path healthy = temporaryDirectory.resolve("healthy-for-issue");
        writeDocument(healthy, "workspace", "doc", "uuid-ok", "Healthy", "# Healthy\n\nContent\n");
        RagLuceneIndexPublisher publisher = publisher();
        pipeline(new RecordingEmbeddingClient(false), new LengthTokenCounter(16)).build(healthy);
        String currentBefore = current(publisher);

        Path incomplete = temporaryDirectory.resolve("snapshot-issue");
        writeDocument(incomplete, "workspace", "doc", "uuid-ok", "Healthy", "# Healthy\n\nContent\n");
        Path broken = incomplete.resolve("workspace").resolve("broken");
        Files.createDirectories(broken);
        Files.writeString(broken.resolve("README.md"), "missing manifest");
        RecordingEmbeddingClient unusedClient = new RecordingEmbeddingClient(false);

        assertThatThrownBy(() -> pipeline(unusedClient, new LengthTokenCounter(16)).build(incomplete))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RAG_INDEX_PIPELINE_INCOMPLETE))
                .hasMessageContaining("issues")
                .hasMessageContaining("INCOMPLETE_DOCUMENT");
        assertThat(unusedClient.calls()).isZero();
        assertThat(current(publisher)).isEqualTo(currentBefore);
    }

    @Test
    void rejectsChunkingDiagnosticsBeforeEmbeddingAndKeepsCurrentVersion() throws Exception {
        Path healthy = temporaryDirectory.resolve("healthy-for-chunking");
        writeDocument(healthy, "workspace", "doc", "uuid-ok", "Healthy", "# Healthy\n\nContent\n");
        RagLuceneIndexPublisher publisher = publisher();
        pipeline(new RecordingEmbeddingClient(false), new LengthTokenCounter(16)).build(healthy);
        String currentBefore = current(publisher);

        Path oversized = temporaryDirectory.resolve("oversized");
        writeDocument(oversized, "workspace", "doc", "uuid-large", "Large",
                "# Large\n\n" + "x".repeat(900) + "\n");
        RecordingEmbeddingClient unusedClient = new RecordingEmbeddingClient(false);

        assertThatThrownBy(() -> pipeline(unusedClient, new LengthTokenCounter(1)).build(oversized))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RAG_INDEX_PIPELINE_INCOMPLETE))
                .hasMessageContaining("oversized blocks")
                .hasMessageContaining("split failures");
        assertThat(unusedClient.calls()).isZero();
        assertThat(current(publisher)).isEqualTo(currentBefore);
    }

    @Test
    void rejectsEmbeddingFailureAndKeepsCurrentVersion() throws Exception {
        Path exported = temporaryDirectory.resolve("embedding-failure");
        writeDocument(exported, "workspace", "doc", "uuid-ok", "Healthy", "# Healthy\n\nContent\n");
        RagLuceneIndexPublisher publisher = publisher();
        pipeline(new RecordingEmbeddingClient(false), new LengthTokenCounter(16)).build(exported);
        String currentBefore = current(publisher);

        RecordingEmbeddingClient failingClient = new RecordingEmbeddingClient(true);
        assertThatThrownBy(() -> pipeline(failingClient, new LengthTokenCounter(16)).build(exported))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RAG_INDEX_PIPELINE_INCOMPLETE))
                .hasMessageContaining("RAG_EMBEDDING_REQUEST_FAILED")
                .hasMessageContaining("batch 0");
        assertThat(failingClient.calls()).isOne();
        assertThat(current(publisher)).isEqualTo(currentBefore);
    }

    @Test
    void wrapsUnexpectedStageFailureWithStageName() throws Exception {
        Path exported = temporaryDirectory.resolve("unexpected");
        writeDocument(exported, "workspace", "doc", "uuid-ok", "Healthy", "# Healthy\n\nContent\n");
        RagTokenCounter failingCounter = new RagTokenCounter() {
            @Override
            public RagTokenCount count(String text, RagEmbeddingInputType inputType) {
                throw new IllegalStateException("counter crashed");
            }

            @Override
            public void close() {
            }
        };

        assertThatThrownBy(() -> pipeline(new RecordingEmbeddingClient(false), failingCounter)
                .build(exported))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.RAG_INDEX_PIPELINE_FAILED))
                .hasMessageContaining("CHUNKING")
                .hasMessageContaining("counter crashed");
        assertThat(publisher().currentIndexDirectory()).isNull();
    }

    private RagIndexBuildPipeline pipeline(RagEmbeddingClient client, RagTokenCounter tokenCounter) {
        return new RagIndexBuildPipeline(objectMapper, tokenCounter, client, publisher());
    }

    private RagLuceneIndexPublisher publisher() {
        RagIndexProperties properties = new RagIndexProperties();
        properties.setRootDirectory(temporaryDirectory.resolve("rag-index"));
        return new RagLuceneIndexPublisher(properties, objectMapper);
    }

    private String current(RagLuceneIndexPublisher publisher) throws Exception {
        return Files.readString(publisher.currentIndexDirectory().getParent().getParent()
                .resolve(RagLuceneIndexPublisher.CURRENT_FILE)).trim();
    }

    private void writeDocument(Path exportedRoot,
                               String workspace,
                               String relativeDirectory,
                               String uuid,
                               String name,
                               String markdown) throws Exception {
        Path directory = exportedRoot.resolve(workspace).resolve(relativeDirectory);
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("README.md"), markdown);
        objectMapper.writeValue(directory.resolve("manifest.json").toFile(), Map.of(
                "dentryUuid", uuid,
                "docName", name,
                "warnings", List.of()
        ));
    }

    private void writeCoverageFailure(Path workspace) throws Exception {
        objectMapper.writeValue(workspace.resolve("_export-report.json").toFile(), Map.of(
                "workspaceName", "Workspace",
                "failedDocuments", List.of(Map.of(
                        "dentryUuid", "uuid-missing",
                        "docName", "Missing",
                        "sourcePath", List.of("Missing"),
                        "errorCode", "EXPORT_FAILED"
                ))
        ));
    }

    private void writeExclusion(Path workspace) throws Exception {
        objectMapper.writeValue(workspace.resolve("_export-report.json").toFile(), Map.of(
                "workspaceName", "Workspace",
                "excludedDocuments", List.of(Map.of(
                        "dentryUuid", "uuid-excluded",
                        "docName", "Table.able",
                        "sourcePath", List.of("Table.able"),
                        "reasonCode", "UNSUPPORTED_TOP_LEVEL_EXTENSION",
                        "extension", ".able"
                )),
                "failedDocuments", List.of()
        ));
    }

    private static final class LengthTokenCounter implements RagTokenCounter {
        private final int charactersPerToken;

        private LengthTokenCounter(int charactersPerToken) {
            this.charactersPerToken = charactersPerToken;
        }

        @Override
        public RagTokenCount count(String text, RagEmbeddingInputType inputType) {
            int tokens = Math.max(1, (text.length() + charactersPerToken - 1) / charactersPerToken);
            return new RagTokenCount("bge-m3", inputType, tokens, 8_192);
        }

        @Override
        public void close() {
        }
    }

    private static final class RecordingEmbeddingClient implements RagEmbeddingClient {
        private final RagEmbeddingModel model = new RagEmbeddingModel(
                RagEmbeddingProviderType.OLLAMA, "bge-m3", 4);
        private final boolean fail;
        private int calls;

        private RecordingEmbeddingClient(boolean fail) {
            this.fail = fail;
        }

        @Override
        public RagEmbeddingModel model() {
            return model;
        }

        @Override
        public int maxBatchSize() {
            return 2;
        }

        @Override
        public RagEmbeddingResult embed(List<String> inputs, RagEmbeddingInputType inputType) {
            calls++;
            if (fail) {
                throw new BusinessException(ErrorCode.RAG_EMBEDDING_REQUEST_FAILED,
                        "model unavailable");
            }
            List<RagEmbeddingVector> vectors = new ArrayList<>();
            for (int index = 0; index < inputs.size(); index++) {
                float hash = Math.floorMod(inputs.get(index).hashCode(), 1000) + 1;
                vectors.add(new RagEmbeddingVector(index, new float[]{1.0f, hash, 0.5f, 0.25f}));
            }
            return new RagEmbeddingResult(
                    model, inputType, vectors, inputs.size(), inputs.size() * 10L,
                    Duration.ofMillis(1));
        }

        private int calls() {
            return calls;
        }
    }
}

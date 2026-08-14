package com.example.dataplatform.rag.smoke;

import com.example.dataplatform.config.RagEmbeddingProperties;
import com.example.dataplatform.config.RagIndexProperties;
import com.example.dataplatform.config.RagTokenizationProperties;
import com.example.dataplatform.rag.client.OllamaEmbeddingClient;
import com.example.dataplatform.rag.component.BgeM3TokenCounter;
import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.example.dataplatform.rag.pipeline.RagIndexBuildPipeline;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class RagIndexBuildPipelineRealCorpusSmokeTests {
    @Test
    @Timeout(value = 60, unit = TimeUnit.MINUTES)
    @EnabledIfSystemProperty(named = "rag.pipeline.snapshot-root", matches = ".+")
    @EnabledIfSystemProperty(named = "rag.pipeline.index-root", matches = ".+")
    @EnabledIfSystemProperty(named = "rag.tokenization.tokenizer-path", matches = ".+")
    void buildsConfiguredCorpusWithOllamaAndPublishesPersistentIndex() throws Exception {
        Path snapshotRoot = Path.of(System.getProperty("rag.pipeline.snapshot-root"))
                .toAbsolutePath().normalize();
        Path indexRoot = Path.of(System.getProperty("rag.pipeline.index-root"))
                .toAbsolutePath().normalize();
        ObjectMapper objectMapper = new ObjectMapper();

        RagTokenizationProperties tokenization = new RagTokenizationProperties();
        tokenization.setTokenizerPath(Path.of(
                System.getProperty("rag.tokenization.tokenizer-path")));
        RagEmbeddingProperties embedding = new RagEmbeddingProperties();
        embedding.setBaseUrl(System.getProperty(
                "rag.embedding.base-url", "http://127.0.0.1:11434"));
        embedding.setModel(System.getProperty("rag.embedding.model", "bge-m3"));
        embedding.setExpectedDimensions(Integer.getInteger(
                "rag.embedding.expected-dimensions", 1_024));
        embedding.setBatchSize(Integer.getInteger("rag.embedding.batch-size", 8));
        embedding.setConnectTimeoutSeconds(5);
        embedding.setRequestTimeoutSeconds(300);
        embedding.setTruncate(false);
        RagIndexProperties index = new RagIndexProperties();
        index.setRootDirectory(indexRoot);
        RagLuceneIndexPublisher publisher = new RagLuceneIndexPublisher(index, objectMapper);

        try (BgeM3TokenCounter tokenCounter = new BgeM3TokenCounter(tokenization)) {
            var report = new RagIndexBuildPipeline(
                    objectMapper,
                    tokenCounter,
                    new OllamaEmbeddingClient(embedding, objectMapper),
                    publisher
            ).build(snapshotRoot);

            assertThat(report.sourceDocuments()).isBetween(300, 10_000);
            assertThat(report.canonicalDocuments()).isBetween(300, 10_000);
            assertThat(report.chunks()).isGreaterThanOrEqualTo(report.canonicalDocuments());
            assertThat(report.embeddings()).isEqualTo(report.chunks());
            assertThat(report.sourceExclusions()).isNotNegative();
            assertThat(report.sourceCoverageFailures()).isZero();
            assertThat(report.snapshotIssues()).isZero();
            assertThat(report.oversizedBlocks()).isZero();
            assertThat(report.splitFailures()).isZero();
            assertThat(report.model().modelName()).isEqualTo("bge-m3");
            assertThat(report.model().dimensions()).isEqualTo(1_024);
            assertThat(report.publication().indexDirectory())
                    .isEqualTo(publisher.currentIndexDirectory());
            assertThat(Files.readString(report.publication().currentPointer()).trim())
                    .isEqualTo(report.publication().manifest().versionId());

            System.out.printf(
                    "RAG pipeline real build: version=%s, sources=%d, exclusions=%d, "
                            + "documents=%d, chunks=%d, batches=%d, dimensions=%d, "
                            + "totalMs=%d, index=%s%n",
                    report.publication().manifest().versionId(), report.sourceDocuments(),
                    report.sourceExclusions(), report.canonicalDocuments(), report.chunks(),
                    report.successfulEmbeddingBatches(), report.model().dimensions(),
                    report.timings().total().toMillis(),
                    report.publication().indexDirectory());
        }
    }
}

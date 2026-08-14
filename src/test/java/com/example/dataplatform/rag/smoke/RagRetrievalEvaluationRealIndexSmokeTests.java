package com.example.dataplatform.rag.smoke;

import com.example.dataplatform.config.RagEmbeddingProperties;
import com.example.dataplatform.config.RagIndexProperties;
import com.example.dataplatform.rag.client.OllamaEmbeddingClient;
import com.example.dataplatform.rag.domain.internal.RagEvaluationMetricAtK;
import com.example.dataplatform.rag.domain.internal.RagEvaluationOptions;
import com.example.dataplatform.rag.evaluation.RagEvaluationDatasetReader;
import com.example.dataplatform.rag.evaluation.RagRetrievalEvaluator;
import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.example.dataplatform.rag.retrieval.RagHybridRetriever;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class RagRetrievalEvaluationRealIndexSmokeTests {
    @Test
    @EnabledIfSystemProperty(named = "rag.evaluation.dataset", matches = ".+")
    @EnabledIfSystemProperty(named = "rag.index.root", matches = ".+")
    void evaluatesExternalQuestionsAgainstCurrentIndexAndOllama() {
        ObjectMapper objectMapper = new ObjectMapper();
        var evaluationCases = new RagEvaluationDatasetReader(objectMapper).read(
                Path.of(System.getProperty("rag.evaluation.dataset")));

        RagIndexProperties indexProperties = new RagIndexProperties();
        indexProperties.setRootDirectory(Path.of(System.getProperty("rag.index.root")));
        RagLuceneIndexPublisher publisher = new RagLuceneIndexPublisher(
                indexProperties, objectMapper);
        OllamaEmbeddingClient client = client(objectMapper);
        var report = new RagRetrievalEvaluator(
                new RagHybridRetriever(client, publisher, objectMapper))
                .evaluate(evaluationCases, RagEvaluationOptions.defaults());

        assertThat(report.caseResults()).hasSize(evaluationCases.size());
        assertThat(report.routeSummaries()).hasSize(3);
        report.routeSummaries().forEach(summary -> {
            RagEvaluationMetricAtK metric = summary.metrics().getLast();
            System.out.printf(
                    "RAG evaluation: version=%s, route=%s, cases=%d, k=%d, "
                            + "hitRate=%.4f, recall=%.4f, mrr=%.4f, totalMs=%d%n",
                    report.indexVersionId(), summary.route(), metric.caseCount(),
                    metric.cutoff(), metric.hitRate(), metric.recall(),
                    metric.meanReciprocalRank(), report.duration().toMillis());
        });
    }

    private OllamaEmbeddingClient client(ObjectMapper objectMapper) {
        RagEmbeddingProperties properties = new RagEmbeddingProperties();
        properties.setBaseUrl(System.getProperty(
                "rag.embedding.base-url", "http://127.0.0.1:11434"));
        properties.setModel(System.getProperty("rag.embedding.model", "bge-m3"));
        properties.setExpectedDimensions(Integer.getInteger(
                "rag.embedding.expected-dimensions", 1024));
        properties.setBatchSize(8);
        properties.setConnectTimeoutSeconds(5);
        properties.setRequestTimeoutSeconds(300);
        properties.setTruncate(false);
        return new OllamaEmbeddingClient(properties, objectMapper);
    }
}

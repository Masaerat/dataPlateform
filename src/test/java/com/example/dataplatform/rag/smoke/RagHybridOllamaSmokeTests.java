package com.example.dataplatform.rag.smoke;

import com.example.dataplatform.config.RagEmbeddingProperties;
import com.example.dataplatform.config.RagIndexProperties;
import com.example.dataplatform.rag.client.OllamaEmbeddingClient;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.internal.RagCanonicalDocument;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbedding;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagChunkingResult;
import com.example.dataplatform.rag.domain.internal.RagDocumentSource;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;
import com.example.dataplatform.rag.domain.internal.RagTextSearchRequest;
import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.example.dataplatform.rag.retrieval.RagHybridRetriever;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RagHybridOllamaSmokeTests {
    @TempDir
    Path temporaryDirectory;

    @Test
    @EnabledIfSystemProperty(named = "rag.embedding.smoke.enabled", matches = "true")
    void ranksSharedLexicalAndSemanticHitFirstWithRealBgeM3() {
        ObjectMapper objectMapper = new ObjectMapper();
        OllamaEmbeddingClient client = client(objectMapper);
        List<TestDocument> testDocuments = List.of(
                document("database", "数据库故障恢复",
                        "数据库损坏后，从最近一次完整备份恢复数据，再应用增量日志。"),
                document("leave", "员工请假流程",
                        "员工在系统中提交请假申请，由直属主管完成审批。"),
                document("frontend", "前端发布说明",
                        "前端静态资源构建完成后上传 CDN，并刷新缓存。")
        );
        List<RagTextChunk> chunks = testDocuments.stream().map(TestDocument::chunk).toList();
        var documentEmbeddings = client.embed(
                chunks.stream().map(RagTextChunk::embeddingText).toList(),
                RagEmbeddingInputType.DOCUMENT);
        List<RagChunkEmbedding> embeddings = new ArrayList<>();
        for (int index = 0; index < chunks.size(); index++) {
            embeddings.add(new RagChunkEmbedding(
                    chunks.get(index).chunkId(), index,
                    documentEmbeddings.vectors().get(index).values()));
        }
        RagChunkingResult chunking = new RagChunkingResult(
                chunks, List.of(), List.of(), chunks.size(), chunks.size(),
                chunks.size(), chunks.size());
        RagChunkEmbeddingResult embeddingResult = new RagChunkEmbeddingResult(
                documentEmbeddings.model(), embeddings, List.of(), List.of(), null,
                chunks.size(), 1, 1, documentEmbeddings.promptTokenCount(),
                documentEmbeddings.duration(), true);
        RagIndexProperties indexProperties = new RagIndexProperties();
        indexProperties.setRootDirectory(temporaryDirectory.resolve("rag-index"));
        RagLuceneIndexPublisher publisher = new RagLuceneIndexPublisher(
                indexProperties, objectMapper);
        publisher.publish(
                chunking, embeddingResult,
                testDocuments.stream().map(TestDocument::document).toList());

        var result = new RagHybridRetriever(client, publisher, objectMapper).search(
                new RagTextSearchRequest(
                        "数据库发生故障以后怎样使用备份恢复？",
                        List.of("semantic-test"), 3));

        assertThat(result.hits()).hasSize(3);
        assertThat(result.hits().getFirst().chunk().chunkId())
                .isEqualTo("chunk-database");
        assertThat(result.hits().getFirst().bm25Rank()).isEqualTo(1);
        assertThat(result.hits().getFirst().vectorRank()).isEqualTo(1);
        assertThat(result.hits().getFirst().bm25Score()).isPositive();
        assertThat(result.hits().getFirst().vectorScore()).isPositive();
        assertThat(result.queryModel()).isEqualTo(documentEmbeddings.model());

        System.out.printf(
                "RAG hybrid Ollama smoke: model=%s, dimensions=%d, hits=%d, "
                        + "topChunk=%s, bm25Rank=%d, vectorRank=%d, rrf=%.6f, "
                        + "queryTokens=%d, embeddingMs=%d, totalMs=%d%n",
                result.queryModel().modelName(), result.queryModel().dimensions(),
                result.hits().size(), result.hits().getFirst().chunk().chunkId(),
                result.hits().getFirst().bm25Rank(),
                result.hits().getFirst().vectorRank(),
                result.hits().getFirst().rrfScore(),
                result.queryPromptTokenCount(),
                result.queryEmbeddingDuration().toMillis(), result.duration().toMillis());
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

    private TestDocument document(String suffix, String name, String text) {
        RagDocumentSource source = new RagDocumentSource(
                "semantic-test", "语义测试知识库", "uuid-" + suffix, name, name,
                false, null, 0, List.of(), temporaryDirectory.resolve("source-" + suffix),
                "source-hash-" + suffix);
        RagCanonicalDocument document = new RagCanonicalDocument(
                "doc-" + suffix, text, "content-hash-" + suffix, source, List.of(source));
        RagTextChunk chunk = new RagTextChunk(
                "chunk-" + suffix, document.documentId(), 0, "section-" + suffix,
                0, List.of(name), 0, text.length(), text,
                "Heading path: " + name + "\n\n" + text, 32,
                List.of("block-" + suffix), List.of(), 0, List.of());
        return new TestDocument(document, chunk);
    }

    private record TestDocument(RagCanonicalDocument document, RagTextChunk chunk) {
    }
}

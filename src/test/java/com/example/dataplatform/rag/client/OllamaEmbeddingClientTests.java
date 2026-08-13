package com.example.dataplatform.rag.client;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.RagEmbeddingProperties;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OllamaEmbeddingClientTests {
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void embedsBatchAndPreservesRequestOrderAndMetadata() throws Exception {
        AtomicReference<JsonNode> capturedRequest = new AtomicReference<>();
        HttpServer server = server(exchange -> {
            capturedRequest.set(objectMapper.readTree(exchange.getRequestBody()));
            respond(exchange, 200, response(3, 4, 9));
        });
        try {
            RagEmbeddingProperties properties = properties(server, 4);
            properties.setExpectedDimensions(4);
            OllamaEmbeddingClient client = new OllamaEmbeddingClient(properties, objectMapper);

            assertThat(client.maxBatchSize()).isEqualTo(4);
            RagEmbeddingResult result = client.embed(
                    List.of("中文文档", "English document", "中英 mixed"),
                    RagEmbeddingInputType.DOCUMENT
            );

            assertThat(result.model().provider()).isEqualTo(RagEmbeddingProviderType.OLLAMA);
            assertThat(result.model().modelName()).isEqualTo("bge-m3");
            assertThat(result.model().dimensions()).isEqualTo(4);
            assertThat(result.inputType()).isEqualTo(RagEmbeddingInputType.DOCUMENT);
            assertThat(result.inputCount()).isEqualTo(3);
            assertThat(result.promptTokenCount()).isEqualTo(9);
            assertThat(result.vectors()).extracting(vector -> vector.inputIndex())
                    .containsExactly(0, 1, 2);
            assertThat(result.vectors().get(0).values()).containsExactly(0.0f, 0.01f, 0.02f, 0.03f);
            assertThat(result.vectors().get(2).values()).containsExactly(2.0f, 2.01f, 2.02f, 2.03f);
            assertThat(result.duration()).isGreaterThanOrEqualTo(java.time.Duration.ZERO);

            JsonNode request = capturedRequest.get();
            assertThat(request.path("model").asText()).isEqualTo("bge-m3");
            assertThat(request.path("truncate").asBoolean()).isFalse();
            assertThat(request.path("input")).extracting(JsonNode::asText)
                    .containsExactly("中文文档", "English document", "中英 mixed");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsInvalidInputBeforeCallingProvider() throws Exception {
        HttpServer server = server(exchange -> respond(exchange, 500, "{}"));
        try {
            OllamaEmbeddingClient client = new OllamaEmbeddingClient(properties(server, 2), objectMapper);

            assertThatThrownBy(() -> client.embed(List.of(), RagEmbeddingInputType.QUERY))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("inputs must not be empty");
            assertThatThrownBy(() -> client.embed(List.of("a", "b", "c"), RagEmbeddingInputType.QUERY))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("inputs must not exceed configured batchSize");
            assertThatThrownBy(() -> client.embed(List.of(" "), RagEmbeddingInputType.QUERY))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("inputs must contain only non-blank text");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsHttpErrorsWithoutExposingProviderBody() throws Exception {
        HttpServer server = server(exchange -> respond(exchange, 404,
                "{\"error\":\"model secret-name not found\"}"));
        try {
            OllamaEmbeddingClient client = new OllamaEmbeddingClient(properties(server, 1), objectMapper);

            assertBusinessError(() -> client.embed(List.of("question"), RagEmbeddingInputType.QUERY),
                    ErrorCode.RAG_EMBEDDING_REQUEST_FAILED,
                    "Ollama embedding request returned HTTP 404")
                    .doesNotContain("secret-name");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsWrongVectorCountAndDimensions() throws Exception {
        AtomicReference<String> response = new AtomicReference<>(response(2, 4, 3));
        HttpServer server = server(exchange -> respond(exchange, 200, response.get()));
        try {
            RagEmbeddingProperties properties = properties(server, 2);
            properties.setExpectedDimensions(4);
            OllamaEmbeddingClient client = new OllamaEmbeddingClient(properties, objectMapper);

            assertBusinessError(() -> client.embed(List.of("one"), RagEmbeddingInputType.DOCUMENT),
                    ErrorCode.RAG_EMBEDDING_RESPONSE_INVALID,
                    "Ollama embedding response vector count does not match input count");

            response.set(response(1, 3, 3));
            assertBusinessError(() -> client.embed(List.of("one"), RagEmbeddingInputType.DOCUMENT),
                    ErrorCode.RAG_EMBEDDING_RESPONSE_INVALID,
                    "Ollama embedding response dimensions do not match configuration");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void reportsUnavailableProviderAsRequestFailure() throws Exception {
        int unusedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            unusedPort = socket.getLocalPort();
        }
        RagEmbeddingProperties properties = new RagEmbeddingProperties();
        properties.setBaseUrl("http://127.0.0.1:" + unusedPort);
        properties.setConnectTimeoutSeconds(1);
        properties.setRequestTimeoutSeconds(1);
        OllamaEmbeddingClient client = new OllamaEmbeddingClient(properties, objectMapper);

        assertBusinessError(() -> client.embed(List.of("question"), RagEmbeddingInputType.QUERY),
                ErrorCode.RAG_EMBEDDING_REQUEST_FAILED,
                "Ollama embedding request failed");
    }

    @Test
    void enforcesConfiguredRequestTimeout() throws Exception {
        CountDownLatch releaseServer = new CountDownLatch(1);
        HttpServer server = server(exchange -> {
            try {
                releaseServer.await();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        try {
            RagEmbeddingProperties properties = properties(server, 1);
            properties.setRequestTimeoutSeconds(1);
            OllamaEmbeddingClient client = new OllamaEmbeddingClient(properties, objectMapper);

            assertBusinessError(() -> client.embed(List.of("question"), RagEmbeddingInputType.QUERY),
                    ErrorCode.RAG_EMBEDDING_REQUEST_FAILED,
                    "Ollama embedding request failed");
        } finally {
            releaseServer.countDown();
            server.stop(0);
        }
    }

    @Test
    void rejectsUnsafeOrInconsistentConfiguration() {
        RagEmbeddingProperties credentials = new RagEmbeddingProperties();
        credentials.setBaseUrl("http://user:password@localhost:11434");
        assertConfigurationRejected(credentials, "baseUrl must be an HTTP(S) origin without credentials or query");

        RagEmbeddingProperties truncating = new RagEmbeddingProperties();
        truncating.setTruncate(true);
        assertConfigurationRejected(truncating, "truncate must remain false to prevent silent text loss");

        RagEmbeddingProperties wrongProvider = new RagEmbeddingProperties();
        wrongProvider.setProvider(RagEmbeddingProviderType.OPENAI_COMPATIBLE);
        assertConfigurationRejected(wrongProvider, "OllamaEmbeddingClient requires provider OLLAMA");
    }

    private void assertConfigurationRejected(RagEmbeddingProperties properties, String message) {
        assertBusinessError(() -> new OllamaEmbeddingClient(properties, objectMapper),
                ErrorCode.RAG_EMBEDDING_CONFIGURATION_INVALID, message);
    }

    private org.assertj.core.api.AbstractStringAssert<?> assertBusinessError(Runnable action,
                                                                             ErrorCode errorCode,
                                                                             String message) {
        AtomicReference<String> actualMessage = new AtomicReference<>();
        assertThatThrownBy(action::run)
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> {
                    BusinessException businessException = (BusinessException) exception;
                    assertThat(businessException.getErrorCode()).isEqualTo(errorCode);
                    assertThat(businessException.getMessage()).contains(message);
                    actualMessage.set(businessException.getMessage());
                });
        return assertThat(actualMessage.get());
    }

    private RagEmbeddingProperties properties(HttpServer server, int batchSize) {
        RagEmbeddingProperties properties = new RagEmbeddingProperties();
        properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.setBatchSize(batchSize);
        properties.setConnectTimeoutSeconds(1);
        properties.setRequestTimeoutSeconds(2);
        return properties;
    }

    private HttpServer server(com.sun.net.httpserver.HttpHandler handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/embed", handler);
        server.start();
        return server;
    }

    private String response(int vectorCount, int dimensions, int tokens) {
        StringBuilder json = new StringBuilder("{\"model\":\"bge-m3\",\"embeddings\":[");
        for (int vectorIndex = 0; vectorIndex < vectorCount; vectorIndex++) {
            if (vectorIndex > 0) {
                json.append(',');
            }
            json.append('[');
            for (int valueIndex = 0; valueIndex < dimensions; valueIndex++) {
                if (valueIndex > 0) {
                    json.append(',');
                }
                json.append(vectorIndex).append('.').append(String.format("%02d", valueIndex));
            }
            json.append(']');
        }
        return json.append("],\"prompt_eval_count\":").append(tokens).append('}').toString();
    }

    private void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}

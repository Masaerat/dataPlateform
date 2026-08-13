package com.example.dataplatform.rag.client;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.RagEmbeddingProperties;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingModel;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingVector;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class OllamaEmbeddingClient implements RagEmbeddingClient {
    private static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final URI embedUri;
    private final RagEmbeddingModel model;
    private final int batchSize;
    private final Duration requestTimeout;
    private final boolean truncate;

    public OllamaEmbeddingClient(RagEmbeddingProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, createHttpClient(properties));
    }

    OllamaEmbeddingClient(RagEmbeddingProperties properties,
                          ObjectMapper objectMapper,
                          HttpClient httpClient) {
        Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
        validateProperties(properties);
        this.embedUri = embedUri(properties.getBaseUrl());
        this.model = new RagEmbeddingModel(
                RagEmbeddingProviderType.OLLAMA,
                properties.getModel().trim(),
                properties.getExpectedDimensions()
        );
        this.batchSize = properties.getBatchSize();
        this.requestTimeout = Duration.ofSeconds(properties.getRequestTimeoutSeconds());
        this.truncate = properties.isTruncate();
    }

    @Override
    public RagEmbeddingModel model() {
        return model;
    }

    @Override
    public int maxBatchSize() {
        return batchSize;
    }

    @Override
    public RagEmbeddingResult embed(List<String> inputs, RagEmbeddingInputType inputType) {
        List<String> validatedInputs = validateInputs(inputs);
        Objects.requireNonNull(inputType, "inputType must not be null");

        HttpRequest request = HttpRequest.newBuilder(embedUri)
                .timeout(requestTimeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(requestBody(validatedInputs)))
                .build();
        long startedAt = System.nanoTime();
        try {
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            byte[] responseBody = readLimited(response.body());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw requestFailed("Ollama embedding request returned HTTP " + response.statusCode());
            }
            return parseResponse(responseBody, validatedInputs.size(), inputType,
                    Duration.ofNanos(System.nanoTime() - startedAt));
        } catch (BusinessException exception) {
            throw exception;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw requestFailed("Ollama embedding request was interrupted");
        } catch (IOException exception) {
            throw requestFailed("Ollama embedding request failed: " + safeMessage(exception));
        } catch (RuntimeException exception) {
            throw requestFailed("Ollama embedding request failed: " + safeMessage(exception));
        }
    }

    private byte[] requestBody(List<String> inputs) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model.modelName());
        body.put("input", inputs);
        body.put("truncate", truncate);
        try {
            return objectMapper.writeValueAsBytes(body);
        } catch (IOException exception) {
            throw requestFailed("Failed to serialize Ollama embedding request");
        }
    }

    private RagEmbeddingResult parseResponse(byte[] body,
                                             int inputCount,
                                             RagEmbeddingInputType inputType,
                                             Duration duration) {
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || !root.isObject()) {
                throw responseInvalid("Ollama embedding response must be a JSON object");
            }
            JsonNode embeddings = root.path("embeddings");
            if (!embeddings.isArray() || embeddings.size() != inputCount) {
                throw responseInvalid("Ollama embedding response vector count does not match input count");
            }
            List<RagEmbeddingVector> vectors = new ArrayList<>(inputCount);
            for (int inputIndex = 0; inputIndex < embeddings.size(); inputIndex++) {
                JsonNode rawVector = embeddings.get(inputIndex);
                if (!rawVector.isArray() || rawVector.size() != model.dimensions()) {
                    throw responseInvalid("Ollama embedding response dimensions do not match configuration");
                }
                float[] values = new float[rawVector.size()];
                for (int valueIndex = 0; valueIndex < rawVector.size(); valueIndex++) {
                    JsonNode rawValue = rawVector.get(valueIndex);
                    if (!rawValue.isNumber()) {
                        throw responseInvalid("Ollama embedding response contains a non-numeric value");
                    }
                    float value = rawValue.floatValue();
                    if (!Float.isFinite(value)) {
                        throw responseInvalid("Ollama embedding response contains a non-finite value");
                    }
                    values[valueIndex] = value;
                }
                vectors.add(new RagEmbeddingVector(inputIndex, values));
            }
            JsonNode promptEvalCount = root.path("prompt_eval_count");
            if (!promptEvalCount.isIntegralNumber() || !promptEvalCount.canConvertToLong()) {
                throw responseInvalid("Ollama embedding response prompt token count is invalid");
            }
            long promptTokenCount = promptEvalCount.longValue();
            if (promptTokenCount < 0) {
                throw responseInvalid("Ollama embedding response prompt token count is invalid");
            }
            return new RagEmbeddingResult(model, inputType, vectors, inputCount, promptTokenCount, duration);
        } catch (BusinessException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw responseInvalid("Failed to parse Ollama embedding response: " + safeMessage(exception));
        }
    }

    private List<String> validateInputs(List<String> inputs) {
        Objects.requireNonNull(inputs, "inputs must not be null");
        if (inputs.isEmpty()) {
            throw new IllegalArgumentException("inputs must not be empty");
        }
        if (inputs.size() > batchSize) {
            throw new IllegalArgumentException("inputs must not exceed configured batchSize");
        }
        for (String input : inputs) {
            if (input == null || input.isBlank()) {
                throw new IllegalArgumentException("inputs must contain only non-blank text");
            }
        }
        return List.copyOf(inputs);
    }

    private byte[] readLimited(InputStream input) throws IOException {
        try (input) {
            byte[] bytes = input.readNBytes(MAX_RESPONSE_BYTES + 1);
            if (bytes.length > MAX_RESPONSE_BYTES) {
                throw responseInvalid("Ollama embedding response exceeds size limit");
            }
            return bytes;
        }
    }

    private static HttpClient createHttpClient(RagEmbeddingProperties properties) {
        Objects.requireNonNull(properties, "properties must not be null");
        if (properties.getConnectTimeoutSeconds() <= 0) {
            throw configurationInvalid("connectTimeoutSeconds must be positive");
        }
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(properties.getConnectTimeoutSeconds()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    private static void validateProperties(RagEmbeddingProperties properties) {
        if (properties.getProvider() != RagEmbeddingProviderType.OLLAMA) {
            throw configurationInvalid("OllamaEmbeddingClient requires provider OLLAMA");
        }
        if (properties.getModel() == null || properties.getModel().isBlank()) {
            throw configurationInvalid("model must not be blank");
        }
        if (properties.getExpectedDimensions() <= 0) {
            throw configurationInvalid("expectedDimensions must be positive");
        }
        if (properties.getBatchSize() <= 0) {
            throw configurationInvalid("batchSize must be positive");
        }
        if (properties.getConnectTimeoutSeconds() <= 0 || properties.getRequestTimeoutSeconds() <= 0) {
            throw configurationInvalid("embedding timeouts must be positive");
        }
        if (properties.isTruncate()) {
            throw configurationInvalid("truncate must remain false to prevent silent text loss");
        }
    }

    private static URI embedUri(String baseUrl) {
        try {
            URI baseUri = URI.create(baseUrl == null ? "" : baseUrl.trim());
            if (!("http".equalsIgnoreCase(baseUri.getScheme()) || "https".equalsIgnoreCase(baseUri.getScheme()))
                    || baseUri.getHost() == null
                    || baseUri.getUserInfo() != null
                    || baseUri.getQuery() != null
                    || baseUri.getFragment() != null
                    || (baseUri.getPath() != null && !baseUri.getPath().isBlank()
                    && !"/".equals(baseUri.getPath()))) {
                throw configurationInvalid("baseUrl must be an HTTP(S) origin without credentials or query");
            }
            String normalized = baseUri.toString().replaceAll("/+$", "");
            return URI.create(normalized + "/api/embed");
        } catch (BusinessException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw configurationInvalid("baseUrl is invalid");
        }
    }

    private BusinessException requestFailed(String message) {
        return new BusinessException(ErrorCode.RAG_EMBEDDING_REQUEST_FAILED, message);
    }

    private BusinessException responseInvalid(String message) {
        return new BusinessException(ErrorCode.RAG_EMBEDDING_RESPONSE_INVALID, message);
    }

    private static BusinessException configurationInvalid(String message) {
        return new BusinessException(ErrorCode.RAG_EMBEDDING_CONFIGURATION_INVALID, message);
    }

    private String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? exception.getClass().getSimpleName() : message;
    }
}

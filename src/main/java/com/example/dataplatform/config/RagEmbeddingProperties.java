package com.example.dataplatform.config;

import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "rag.embedding")
public class RagEmbeddingProperties {
    private boolean enabled;
    private RagEmbeddingProviderType provider = RagEmbeddingProviderType.OLLAMA;
    private String baseUrl = "http://127.0.0.1:11434";
    private String model = "bge-m3";
    private int expectedDimensions = 1024;
    private int batchSize = 8;
    private int connectTimeoutSeconds = 5;
    private int requestTimeoutSeconds = 120;
    private boolean truncate;
    @ToString.Exclude
    private String apiKey;
}

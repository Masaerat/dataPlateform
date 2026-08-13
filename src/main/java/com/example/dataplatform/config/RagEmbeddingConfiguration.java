package com.example.dataplatform.config;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.client.OllamaEmbeddingClient;
import com.example.dataplatform.rag.client.RagEmbeddingClient;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RagEmbeddingProperties.class)
public class RagEmbeddingConfiguration {
    @Bean
    @ConditionalOnProperty(prefix = "rag.embedding", name = "enabled", havingValue = "true")
    public RagEmbeddingClient ragEmbeddingClient(RagEmbeddingProperties properties,
                                                 ObjectMapper objectMapper) {
        if (properties.getProvider() == RagEmbeddingProviderType.OLLAMA) {
            return new OllamaEmbeddingClient(properties, objectMapper);
        }
        throw new BusinessException(
                ErrorCode.RAG_EMBEDDING_CONFIGURATION_INVALID,
                "Embedding provider is not implemented: " + properties.getProvider()
        );
    }
}

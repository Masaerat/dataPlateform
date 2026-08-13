package com.example.dataplatform.config;

import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.client.OllamaEmbeddingClient;
import com.example.dataplatform.rag.client.RagEmbeddingClient;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class RagEmbeddingConfigurationTests {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(RagEmbeddingConfiguration.class)
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    void keepsEmbeddingDisabledByDefault() {
        contextRunner.run(context -> {
            assertThat(context).doesNotHaveBean(RagEmbeddingClient.class);
            RagEmbeddingProperties properties = context.getBean(RagEmbeddingProperties.class);
            assertThat(properties.isEnabled()).isFalse();
            assertThat(properties.getProvider()).isEqualTo(RagEmbeddingProviderType.OLLAMA);
            assertThat(properties.getBaseUrl()).isEqualTo("http://127.0.0.1:11434");
            assertThat(properties.getModel()).isEqualTo("bge-m3");
            assertThat(properties.getExpectedDimensions()).isEqualTo(1024);
            assertThat(properties.getBatchSize()).isEqualTo(8);
            assertThat(properties.isTruncate()).isFalse();
        });
    }

    @Test
    void bindsExternalPropertiesAndCreatesOllamaAdapter() {
        contextRunner.withPropertyValues(
                "rag.embedding.enabled=true",
                "rag.embedding.provider=OLLAMA",
                "rag.embedding.base-url=http://localhost:22434",
                "rag.embedding.model=custom-local-model",
                "rag.embedding.expected-dimensions=768",
                "rag.embedding.batch-size=4",
                "rag.embedding.connect-timeout-seconds=2",
                "rag.embedding.request-timeout-seconds=30",
                "rag.embedding.truncate=false"
        ).run(context -> {
            assertThat(context).hasSingleBean(RagEmbeddingClient.class);
            assertThat(context.getBean(RagEmbeddingClient.class)).isInstanceOf(OllamaEmbeddingClient.class);
            RagEmbeddingProperties properties = context.getBean(RagEmbeddingProperties.class);
            assertThat(properties.getModel()).isEqualTo("custom-local-model");
            assertThat(properties.getExpectedDimensions()).isEqualTo(768);
            assertThat(properties.getBatchSize()).isEqualTo(4);
        });
    }

    @Test
    void rejectsConfiguredProviderUntilItsAdapterExists() {
        contextRunner.withPropertyValues(
                "rag.embedding.enabled=true",
                "rag.embedding.provider=OPENAI_COMPATIBLE"
        ).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .rootCause()
                    .extracting("errorCode")
                    .isEqualTo(ErrorCode.RAG_EMBEDDING_CONFIGURATION_INVALID);
        });
    }
}

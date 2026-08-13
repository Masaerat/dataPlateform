package com.example.dataplatform.config;

import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.component.RagTokenCounter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class RagTokenizationConfigurationTests {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(RagTokenizationConfiguration.class);

    @Test
    void remainsDisabledByDefaultWithoutTokenizerFile() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(RagTokenCounter.class);
            assertThat(context).hasSingleBean(RagTokenizationProperties.class);
            RagTokenizationProperties properties = context.getBean(RagTokenizationProperties.class);
            assertThat(properties.isEnabled()).isFalse();
            assertThat(properties.getModel()).isEqualTo("bge-m3");
            assertThat(properties.getMaxContextTokens()).isEqualTo(8192);
            assertThat(properties.getExpectedSha256())
                    .isEqualTo(RagTokenizationProperties.BGE_M3_TOKENIZER_SHA256);
        });
    }

    @Test
    void bindsConfigurationWithoutLoadingDisabledTokenizer() {
        contextRunner.withPropertyValues(
                "rag.tokenization.model=bge-m3",
                "rag.tokenization.tokenizer-path=C:/models/bge/tokenizer.json",
                "rag.tokenization.max-context-tokens=4096"
        ).run(context -> {
            assertThat(context).hasNotFailed();
            RagTokenizationProperties properties = context.getBean(RagTokenizationProperties.class);
            assertThat(properties.getTokenizerPath().toString().replace('\\', '/'))
                    .isEqualTo("C:/models/bge/tokenizer.json");
            assertThat(properties.getMaxContextTokens()).isEqualTo(4096);
        });
    }

    @Test
    void enablingWithMissingTokenizerFailsClearly() {
        contextRunner.withPropertyValues(
                "rag.tokenization.enabled=true",
                "rag.tokenization.tokenizer-path=target/missing-bge-tokenizer.json"
        ).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .rootCause()
                    .extracting("errorCode")
                    .isEqualTo(ErrorCode.RAG_TOKENIZATION_CONFIGURATION_INVALID);
        });
    }
}

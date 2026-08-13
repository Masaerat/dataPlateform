package com.example.dataplatform.rag.smoke;

import com.example.dataplatform.config.RagEmbeddingProperties;
import com.example.dataplatform.config.RagTokenizationProperties;
import com.example.dataplatform.rag.client.OllamaEmbeddingClient;
import com.example.dataplatform.rag.component.BgeM3TokenCounter;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.internal.RagTokenCount;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BgeM3TokenCounterRealModelSmokeTests {
    private static final String LONG_SAMPLE = String.join(" ", java.util.Collections.nCopies(700, "token"));
    private static final String OVER_CONTEXT_SAMPLE =
            String.join(" ", java.util.Collections.nCopies(4_100, "token"));
    private static final List<String> SAMPLES = List.of(
            "如何重置忘记的用户密码？",
            "Reset a forgotten password from the sign-in page.",
            "登录 password 忘记后如何 reset？",
            "| 参数 | 值 |\n| --- | --- |\n| enabled | true |",
            "```java\nSystem.out.println(42);\n```"
    );

    @Test
    @EnabledIfSystemProperty(named = "rag.tokenization.smoke.enabled", matches = "true")
    void countsOfficialBgeM3TokenizerSamplesDeterministically() {
        try (BgeM3TokenCounter counter = counter()) {
            assertThat(SAMPLES.stream()
                    .map(text -> counter.count(text, RagEmbeddingInputType.DOCUMENT).tokenCount()))
                    .containsExactly(11, 14, 11, 28, 17);
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "rag.tokenization.smoke.enabled", matches = "true")
    void matchesOllamaPromptTokenCountForEverySample() {
        OllamaEmbeddingClient embeddingClient = embeddingClient();
        try (BgeM3TokenCounter counter = counter()) {
            for (String sample : SAMPLES) {
                int localCount = counter.count(sample, RagEmbeddingInputType.DOCUMENT).tokenCount();
                long ollamaCount = embeddingClient
                        .embed(List.of(sample), RagEmbeddingInputType.DOCUMENT)
                        .promptTokenCount();
                assertThat(localCount).isEqualTo(ollamaCount);
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "rag.tokenization.smoke.enabled", matches = "true")
    void doesNotSilentlyTruncateTextBeyondDjlDefaultLength() {
        OllamaEmbeddingClient embeddingClient = embeddingClient();
        try (BgeM3TokenCounter counter = counter()) {
            int localCount = counter.count(LONG_SAMPLE, RagEmbeddingInputType.DOCUMENT).tokenCount();
            long ollamaCount = embeddingClient
                    .embed(List.of(LONG_SAMPLE), RagEmbeddingInputType.DOCUMENT)
                    .promptTokenCount();

            assertThat(localCount).isGreaterThan(512);
            assertThat(localCount).isEqualTo(ollamaCount);

            RagTokenCount overContext = counter.count(OVER_CONTEXT_SAMPLE, RagEmbeddingInputType.DOCUMENT);
            assertThat(overContext.tokenCount()).isGreaterThan(overContext.maxContextTokens());
            assertThat(overContext.exceedsContext()).isTrue();
        }
    }

    private BgeM3TokenCounter counter() {
        RagTokenizationProperties properties = new RagTokenizationProperties();
        properties.setTokenizerPath(Path.of(System.getProperty(
                "rag.tokenization.tokenizer-path",
                ".rag-models/bge-m3/tokenizer.json"
        )));
        return new BgeM3TokenCounter(properties);
    }

    private OllamaEmbeddingClient embeddingClient() {
        RagEmbeddingProperties properties = new RagEmbeddingProperties();
        properties.setBaseUrl(System.getProperty("rag.embedding.base-url", "http://127.0.0.1:11434"));
        properties.setModel("bge-m3");
        properties.setExpectedDimensions(1024);
        properties.setBatchSize(1);
        properties.setRequestTimeoutSeconds(300);
        properties.setTruncate(false);
        return new OllamaEmbeddingClient(properties, new ObjectMapper());
    }
}

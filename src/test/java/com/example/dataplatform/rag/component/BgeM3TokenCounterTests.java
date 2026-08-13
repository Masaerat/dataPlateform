package com.example.dataplatform.rag.component;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.RagTokenizationProperties;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.internal.RagTokenCount;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BgeM3TokenCounterTests {
    @TempDir
    Path tempDirectory;

    @Test
    void returnsModelAwareCountForDocumentAndQuery() {
        try (BgeM3TokenCounter counter = counter(text -> text.codePointCount(0, text.length()) + 2)) {
            RagTokenCount document = counter.count("中文 text", RagEmbeddingInputType.DOCUMENT);
            RagTokenCount query = counter.count("question", RagEmbeddingInputType.QUERY);

            assertThat(document.modelName()).isEqualTo("bge-m3");
            assertThat(document.inputType()).isEqualTo(RagEmbeddingInputType.DOCUMENT);
            assertThat(document.tokenCount()).isEqualTo(9);
            assertThat(document.maxContextTokens()).isEqualTo(8192);
            assertThat(query.tokenCount()).isEqualTo(10);
        }
    }

    @Test
    void rejectsBlankInputAndUseAfterClose() {
        BgeM3TokenCounter counter = counter(text -> 3);
        assertThatThrownBy(() -> counter.count(" ", RagEmbeddingInputType.QUERY))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("text must not be blank");

        counter.close();
        counter.close();

        assertBusinessError(() -> counter.count("question", RagEmbeddingInputType.QUERY),
                ErrorCode.RAG_TOKENIZATION_FAILED, "Token counter is closed");
    }

    @Test
    void serializesConcurrentNativeAccessAndReturnsStableCounts() throws Exception {
        AtomicInteger activeCalls = new AtomicInteger();
        AtomicInteger maxActiveCalls = new AtomicInteger();
        try (BgeM3TokenCounter counter = counter(text -> {
            int active = activeCalls.incrementAndGet();
            maxActiveCalls.accumulateAndGet(active, Math::max);
            try {
                return text.length() + 2;
            } finally {
                activeCalls.decrementAndGet();
            }
        }); var executor = Executors.newFixedThreadPool(8)) {
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int index = 0; index < 100; index++) {
                tasks.add(() -> counter.count("stable", RagEmbeddingInputType.DOCUMENT).tokenCount());
            }
            assertThat(executor.invokeAll(tasks))
                    .allSatisfy(future -> assertThat(future.get()).isEqualTo(8));
            assertThat(maxActiveCalls).hasValue(1);
        }
    }

    @Test
    void rejectsMissingAndMismatchedTokenizerResources() throws IOException {
        RagTokenizationProperties missing = properties(tempDirectory.resolve("missing.json"));
        assertConfigurationError(missing, "tokenizerPath must be a regular file");

        Path tokenizer = tempDirectory.resolve("tokenizer.json");
        Files.writeString(tokenizer, "{}");
        RagTokenizationProperties mismatched = properties(tokenizer);
        assertConfigurationError(mismatched, "tokenizer SHA-256 does not match configuration");
    }

    @Test
    void rejectsUnsupportedModelAndInvalidDigest() throws IOException {
        Path tokenizer = tempDirectory.resolve("tokenizer.json");
        Files.writeString(tokenizer, "{}");

        RagTokenizationProperties unsupported = properties(tokenizer);
        unsupported.setModel("another-model");
        assertConfigurationError(unsupported, "requires model bge-m3");

        RagTokenizationProperties invalidDigest = properties(tokenizer);
        invalidDigest.setExpectedSha256("not-a-sha256");
        assertConfigurationError(invalidDigest, "expectedSha256 must be a 64-character");
    }

    @Test
    void wrapsTokenizerRuntimeFailure() {
        try (BgeM3TokenCounter counter = counter(text -> {
            throw new IllegalStateException("native failure");
        })) {
            assertBusinessError(() -> counter.count("question", RagEmbeddingInputType.QUERY),
                    ErrorCode.RAG_TOKENIZATION_FAILED, "native failure");
        }
    }

    private BgeM3TokenCounter counter(java.util.function.ToIntFunction<String> encoder) {
        return new BgeM3TokenCounter("bge-m3", 8192, encoder, () -> { });
    }

    private RagTokenizationProperties properties(Path tokenizerPath) {
        RagTokenizationProperties properties = new RagTokenizationProperties();
        properties.setTokenizerPath(tokenizerPath);
        return properties;
    }

    private void assertConfigurationError(RagTokenizationProperties properties, String message) {
        assertBusinessError(() -> new BgeM3TokenCounter(properties),
                ErrorCode.RAG_TOKENIZATION_CONFIGURATION_INVALID, message);
    }

    private void assertBusinessError(Runnable action, ErrorCode errorCode, String message) {
        assertThatThrownBy(action::run)
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> {
                    BusinessException businessException = (BusinessException) exception;
                    assertThat(businessException.getErrorCode()).isEqualTo(errorCode);
                    assertThat(businessException.getMessage()).contains(message);
                });
    }
}

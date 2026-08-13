package com.example.dataplatform.rag.smoke;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.RagEmbeddingProperties;
import com.example.dataplatform.rag.client.OllamaEmbeddingClient;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OllamaEmbeddingRealModelSmokeTests {
    @Test
    @EnabledIfSystemProperty(named = "rag.embedding.smoke.enabled", matches = "true")
    void embedsChineseEnglishAndMixedTextWithStableDimensionsAndUsefulSimilarity() {
        OllamaEmbeddingClient client = client();
        client.embed(List.of("模型预热"), RagEmbeddingInputType.QUERY);

        RagEmbeddingResult single = client.embed(
                List.of("如何重置忘记的用户密码？"),
                RagEmbeddingInputType.QUERY
        );
        List<String> batchInputs = List.of(
                "用户忘记密码后，可以在登录页面通过手机号验证码重置密码。",
                "数据库每天凌晨执行全量备份，并把备份文件保存到独立磁盘。",
                "Reset a forgotten password from the sign-in page.",
                "登录 password 忘记后如何 reset？",
                "知识库检索会同时使用关键词和向量召回。",
                "The service health check returns the current application status.",
                "管理员可以冻结存在风险的账号。",
                "Markdown tables should remain intact during parsing."
        );
        RagEmbeddingResult batch = client.embed(batchInputs, RagEmbeddingInputType.DOCUMENT);

        assertThat(single.model().modelName()).isEqualTo(modelName());
        assertThat(single.model().dimensions()).isEqualTo(expectedDimensions());
        assertThat(single.vectors()).hasSize(1);
        assertThat(batch.vectors()).hasSize(8);
        assertThat(batch.vectors()).allSatisfy(vector -> {
            assertThat(vector.values()).hasSize(expectedDimensions());
            for (float value : vector.values()) {
                assertThat(Float.isFinite(value)).isTrue();
            }
        });
        double related = cosine(single.vectors().getFirst().values(), batch.vectors().get(0).values());
        double unrelated = cosine(single.vectors().getFirst().values(), batch.vectors().get(1).values());
        assertThat(related).isGreaterThan(unrelated);

        System.out.printf(
                "RAG embedding smoke: model=%s, dimensions=%d, singleMs=%d, singleTokens=%d, "
                        + "batch8Ms=%d, batchTokens=%d, related=%.4f, unrelated=%.4f%n",
                single.model().modelName(),
                single.model().dimensions(),
                single.duration().toMillis(),
                single.promptTokenCount(),
                batch.duration().toMillis(),
                batch.promptTokenCount(),
                related,
                unrelated
        );
    }

    @Test
    @EnabledIfSystemProperty(named = "rag.embedding.smoke.enabled", matches = "true")
    void rejectsOverlongInputInsteadOfSilentlyTruncatingIt() {
        String overlong = "这是用于验证超长文本不会被静默截断的内容。".repeat(10_000);

        assertThatThrownBy(() -> client().embed(List.of(overlong), RagEmbeddingInputType.DOCUMENT))
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(ErrorCode.RAG_EMBEDDING_REQUEST_FAILED));
    }

    private OllamaEmbeddingClient client() {
        RagEmbeddingProperties properties = new RagEmbeddingProperties();
        properties.setBaseUrl(System.getProperty("rag.embedding.base-url", "http://127.0.0.1:11434"));
        properties.setModel(modelName());
        properties.setExpectedDimensions(expectedDimensions());
        properties.setBatchSize(8);
        properties.setConnectTimeoutSeconds(5);
        properties.setRequestTimeoutSeconds(300);
        properties.setTruncate(false);
        return new OllamaEmbeddingClient(properties, new ObjectMapper());
    }

    private String modelName() {
        return System.getProperty("rag.embedding.model", "bge-m3");
    }

    private int expectedDimensions() {
        return Integer.getInteger("rag.embedding.expected-dimensions", 1024);
    }

    private double cosine(float[] left, float[] right) {
        double dot = 0;
        double leftNorm = 0;
        double rightNorm = 0;
        for (int index = 0; index < left.length; index++) {
            dot += left[index] * right[index];
            leftNorm += left[index] * left[index];
            rightNorm += right[index] * right[index];
        }
        return dot / (Math.sqrt(leftNorm) * Math.sqrt(rightNorm));
    }
}

package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingProviderType;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagEmbeddingDomainTests {
    @Test
    void defensivelyCopiesVectorValuesAndResultList() {
        float[] source = {0.1f, 0.2f};
        RagEmbeddingVector vector = new RagEmbeddingVector(0, source);
        source[0] = 9.0f;
        float[] returned = vector.values();
        returned[1] = 8.0f;

        RagEmbeddingResult result = new RagEmbeddingResult(
                new RagEmbeddingModel(RagEmbeddingProviderType.OLLAMA, "bge-m3", 2),
                RagEmbeddingInputType.DOCUMENT,
                List.of(vector),
                1,
                3,
                Duration.ofMillis(10)
        );

        assertThat(vector.values()).containsExactly(0.1f, 0.2f);
        assertThatThrownBy(() -> result.vectors().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsNonFiniteValuesAndMismatchedDimensions() {
        assertThatThrownBy(() -> new RagEmbeddingVector(0, new float[]{Float.NaN}))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("values must contain only finite numbers");

        RagEmbeddingVector vector = new RagEmbeddingVector(0, new float[]{1.0f});
        assertThatThrownBy(() -> new RagEmbeddingResult(
                new RagEmbeddingModel(RagEmbeddingProviderType.OLLAMA, "bge-m3", 2),
                RagEmbeddingInputType.QUERY,
                List.of(vector),
                1,
                1,
                Duration.ZERO
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("vector dimensions must match model dimensions");
    }
}

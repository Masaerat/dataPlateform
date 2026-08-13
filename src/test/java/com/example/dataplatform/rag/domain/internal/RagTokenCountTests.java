package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagTokenCountTests {
    @Test
    void reportsWhetherCountExceedsModelContext() {
        RagTokenCount within = new RagTokenCount("bge-m3", RagEmbeddingInputType.DOCUMENT, 8192, 8192);
        RagTokenCount over = new RagTokenCount("bge-m3", RagEmbeddingInputType.QUERY, 8193, 8192);

        assertThat(within.exceedsContext()).isFalse();
        assertThat(over.exceedsContext()).isTrue();
    }

    @Test
    void rejectsInvalidCountsAndModel() {
        assertThatThrownBy(() -> new RagTokenCount(" ", RagEmbeddingInputType.DOCUMENT, 1, 8192))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("modelName must not be blank");
        assertThatThrownBy(() -> new RagTokenCount("bge-m3", RagEmbeddingInputType.DOCUMENT, 0, 8192))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("tokenCount must be positive");
    }
}

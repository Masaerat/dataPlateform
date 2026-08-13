package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagMarkdownBlockType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagChunkingDomainTests {
    @Test
    void providesConservativeDefaultsAndValidatesLimits() {
        assertThat(RagChunkingOptions.defaults())
                .isEqualTo(new RagChunkingOptions(512, 768, 96));

        assertThatThrownBy(() -> new RagChunkingOptions(0, 768, 96))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RagChunkingOptions(512, 511, 96))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RagChunkingOptions(512, 768, 512))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void resultCollectionsAreImmutableAndCountsMustMatch() {
        RagTextChunk chunk = new RagTextChunk(
                "chunk", "doc", 0, "section", 0, List.of("Title"),
                0, 4, "Body", "Heading path: Title\n\nBody", 12,
                List.of("block"), List.of(), 0
        );
        RagOversizedBlock oversized = new RagOversizedBlock(
                "doc", "section", 0, "large", RagMarkdownBlockType.TABLE,
                List.of("Title"), 5, 10, "Large", 900, 768
        );
        RagChunkingResult result = new RagChunkingResult(
                List.of(chunk), List.of(oversized), 1, 1, 1, 2
        );

        assertThatThrownBy(() -> result.chunks().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.oversizedBlocks().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new RagChunkingResult(List.of(chunk), List.of(), 1, 0, 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

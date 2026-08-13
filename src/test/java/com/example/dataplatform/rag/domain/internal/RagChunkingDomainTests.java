package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagMarkdownBlockType;
import com.example.dataplatform.rag.domain.enums.RagBlockSplitStrategy;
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
                List.of("block"), List.of(), 0, List.of()
        );
        RagOversizedBlock oversized = new RagOversizedBlock(
                "doc", "section", 0, "large", RagMarkdownBlockType.TABLE,
                List.of("Title"), 5, 10, "Large", 900, 768
        );
        RagChunkingResult result = new RagChunkingResult(
                List.of(chunk), List.of(oversized), List.of(), 1, 1, 1, 2
        );

        assertThatThrownBy(() -> result.chunks().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.oversizedBlocks().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new RagChunkingResult(
                List.of(chunk), List.of(), List.of(), 1, 0, 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void fragmentPreservesSourceRangeAndSeparatesEmbeddingContext() {
        RagBlockFragment fragment = new RagBlockFragment(
                "fragment", "block", 1, 3, RagMarkdownBlockType.TABLE,
                RagBlockSplitStrategy.TABLE_ROWS_WITH_HEADER,
                10, 19, "| b | 2 |", "| h |\n|---|\n", "", 25
        );

        assertThat(fragment.embeddingPrefix() + fragment.rawMarkdown() + fragment.embeddingSuffix())
                .isEqualTo("| h |\n|---|\n| b | 2 |");
        assertThatThrownBy(() -> new RagBlockFragment(
                "fragment", "block", 0, 1, RagMarkdownBlockType.TABLE,
                RagBlockSplitStrategy.TABLE_ROWS_WITH_HEADER,
                0, 1, "x", "", "", 1
        )).isInstanceOf(IllegalArgumentException.class);
    }
}

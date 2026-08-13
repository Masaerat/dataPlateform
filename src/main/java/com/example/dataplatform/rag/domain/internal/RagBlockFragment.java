package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagBlockSplitStrategy;
import com.example.dataplatform.rag.domain.enums.RagMarkdownBlockType;

import java.util.Objects;

public record RagBlockFragment(
        String fragmentId,
        String blockId,
        int fragmentIndex,
        int fragmentCount,
        RagMarkdownBlockType blockType,
        RagBlockSplitStrategy splitStrategy,
        int startOffset,
        int endOffset,
        String rawMarkdown,
        String embeddingPrefix,
        String embeddingSuffix,
        int tokenCount
) {
    public RagBlockFragment {
        Objects.requireNonNull(fragmentId, "fragmentId must not be null");
        Objects.requireNonNull(blockId, "blockId must not be null");
        Objects.requireNonNull(blockType, "blockType must not be null");
        Objects.requireNonNull(splitStrategy, "splitStrategy must not be null");
        Objects.requireNonNull(rawMarkdown, "rawMarkdown must not be null");
        embeddingPrefix = embeddingPrefix == null ? "" : embeddingPrefix;
        embeddingSuffix = embeddingSuffix == null ? "" : embeddingSuffix;
        if (fragmentIndex < 0 || fragmentCount <= 1 || fragmentIndex >= fragmentCount) {
            throw new IllegalArgumentException("Fragment indexes are invalid");
        }
        if (startOffset < 0 || endOffset <= startOffset
                || rawMarkdown.length() != endOffset - startOffset) {
            throw new IllegalArgumentException("Fragment source range is invalid");
        }
        if (rawMarkdown.isBlank() || tokenCount <= 0) {
            throw new IllegalArgumentException("Fragment content and token count must be positive");
        }
        if (splitStrategy == RagBlockSplitStrategy.NONE) {
            throw new IllegalArgumentException("Fragment split strategy must be specific");
        }
    }
}

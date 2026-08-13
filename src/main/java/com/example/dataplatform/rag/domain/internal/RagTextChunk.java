package com.example.dataplatform.rag.domain.internal;

import java.util.List;
import java.util.Objects;

public record RagTextChunk(
        String chunkId,
        String documentId,
        int chunkIndex,
        String sectionId,
        int sectionIndex,
        List<String> headingPath,
        int startOffset,
        int endOffset,
        String rawMarkdown,
        String embeddingText,
        int tokenCount,
        List<String> blockIds,
        List<String> overlapBlockIds,
        int overlapTokenCount,
        List<RagBlockFragment> blockFragments
) {
    public RagTextChunk {
        Objects.requireNonNull(chunkId, "chunkId must not be null");
        Objects.requireNonNull(documentId, "documentId must not be null");
        Objects.requireNonNull(sectionId, "sectionId must not be null");
        headingPath = headingPath == null ? List.of() : List.copyOf(headingPath);
        Objects.requireNonNull(rawMarkdown, "rawMarkdown must not be null");
        Objects.requireNonNull(embeddingText, "embeddingText must not be null");
        blockIds = blockIds == null ? List.of() : List.copyOf(blockIds);
        overlapBlockIds = overlapBlockIds == null ? List.of() : List.copyOf(overlapBlockIds);
        blockFragments = blockFragments == null ? List.of() : List.copyOf(blockFragments);
        if (headingPath.stream().anyMatch(Objects::isNull)
                || blockIds.stream().anyMatch(Objects::isNull)
                || overlapBlockIds.stream().anyMatch(Objects::isNull)
                || blockFragments.stream().anyMatch(Objects::isNull)) {
            throw new NullPointerException("Chunk collections must not contain null elements");
        }
        if (chunkIndex < 0 || sectionIndex < 0) {
            throw new IllegalArgumentException("Chunk and section indexes must not be negative");
        }
        if (startOffset < 0 || endOffset <= startOffset) {
            throw new IllegalArgumentException("Chunk offsets are invalid");
        }
        if (rawMarkdown.isBlank() || embeddingText.isBlank() || blockIds.isEmpty()) {
            throw new IllegalArgumentException("Chunk content and blockIds must not be empty");
        }
        if (tokenCount <= 0 || overlapTokenCount < 0) {
            throw new IllegalArgumentException("Chunk token counts are invalid");
        }
        if (!blockIds.containsAll(overlapBlockIds)) {
            throw new IllegalArgumentException("overlapBlockIds must be included in blockIds");
        }
        for (RagBlockFragment fragment : blockFragments) {
            if (!blockIds.contains(fragment.blockId())) {
                throw new IllegalArgumentException("blockFragments must refer to included blockIds");
            }
        }
    }
}

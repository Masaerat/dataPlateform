package com.example.dataplatform.rag.domain.internal;

import java.util.List;
import java.util.Objects;

public record RagChunkingResult(
        List<RagTextChunk> chunks,
        List<RagOversizedBlock> oversizedBlocks,
        List<RagBlockSplitFailure> splitFailures,
        int inputDocuments,
        int chunkedDocuments,
        int inputSections,
        int inputBlocks
) {
    public RagChunkingResult {
        chunks = chunks == null ? List.of() : List.copyOf(chunks);
        oversizedBlocks = oversizedBlocks == null ? List.of() : List.copyOf(oversizedBlocks);
        splitFailures = splitFailures == null ? List.of() : List.copyOf(splitFailures);
        if (chunks.stream().anyMatch(Objects::isNull)
                || oversizedBlocks.stream().anyMatch(Objects::isNull)
                || splitFailures.stream().anyMatch(Objects::isNull)) {
            throw new NullPointerException("Chunking collections must not contain null elements");
        }
        if (inputDocuments < 0 || chunkedDocuments < 0 || inputSections < 0 || inputBlocks < 0) {
            throw new IllegalArgumentException("Chunking counts must not be negative");
        }
        if (chunkedDocuments > inputDocuments) {
            throw new IllegalArgumentException("chunkedDocuments must not exceed inputDocuments");
        }
        long actualChunkedDocuments = chunks.stream().map(RagTextChunk::documentId).distinct().count();
        if (chunkedDocuments != actualChunkedDocuments) {
            throw new IllegalArgumentException("chunkedDocuments must match chunks");
        }
    }
}

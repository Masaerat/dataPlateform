package com.example.dataplatform.rag.component.splitter;

import com.example.dataplatform.rag.component.RagTokenCounter;
import com.example.dataplatform.rag.domain.enums.RagBlockSplitFailureReason;
import com.example.dataplatform.rag.domain.enums.RagBlockSplitStrategy;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.internal.RagBlockSplitFailure;
import com.example.dataplatform.rag.domain.internal.RagBlockSplitResult;
import com.example.dataplatform.rag.domain.internal.RagMarkdownBlock;

import java.util.Objects;

public final class RagStructuredBlockSplitter {
    private final RagTokenCounter tokenCounter;
    private final RagMarkdownTableSplitter tableSplitter;
    private final RagFencedCodeSplitter fencedCodeSplitter;
    private final RagMarkdownListSplitter listSplitter;

    public RagStructuredBlockSplitter(RagTokenCounter tokenCounter) {
        this.tokenCounter = Objects.requireNonNull(tokenCounter, "tokenCounter must not be null");
        this.tableSplitter = new RagMarkdownTableSplitter(tokenCounter);
        this.fencedCodeSplitter = new RagFencedCodeSplitter(tokenCounter);
        this.listSplitter = new RagMarkdownListSplitter(tokenCounter);
    }

    public RagBlockSplitResult split(String documentId,
                                     String sectionId,
                                     String titleContext,
                                     RagMarkdownBlock block,
                                     int maxTokens) {
        Objects.requireNonNull(documentId, "documentId must not be null");
        Objects.requireNonNull(sectionId, "sectionId must not be null");
        Objects.requireNonNull(titleContext, "titleContext must not be null");
        Objects.requireNonNull(block, "block must not be null");
        return switch (block.type()) {
            case TABLE -> tableSplitter.split(documentId, sectionId, titleContext, block, maxTokens);
            case FENCED_CODE -> fencedCodeSplitter.split(documentId, sectionId, titleContext, block, maxTokens);
            case LIST -> listSplitter.split(documentId, sectionId, titleContext, block, maxTokens);
            default -> RagBlockSplitResult.failed(new RagBlockSplitFailure(
                    documentId,
                    sectionId,
                    block.blockId(),
                    block.type(),
                    RagBlockSplitStrategy.NONE,
                    RagBlockSplitFailureReason.UNSUPPORTED_BLOCK_TYPE,
                    count(titleContext + block.rawMarkdown()),
                    maxTokens,
                    "Only TABLE, FENCED_CODE and LIST blocks have safe split rules"
            ));
        };
    }

    private int count(String text) {
        return tokenCounter.count(text, RagEmbeddingInputType.DOCUMENT).tokenCount();
    }
}

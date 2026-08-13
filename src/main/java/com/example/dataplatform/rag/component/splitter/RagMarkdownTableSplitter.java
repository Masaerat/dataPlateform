package com.example.dataplatform.rag.component.splitter;

import com.example.dataplatform.rag.component.RagTokenCounter;
import com.example.dataplatform.rag.domain.enums.RagBlockSplitFailureReason;
import com.example.dataplatform.rag.domain.enums.RagBlockSplitStrategy;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.internal.RagBlockFragment;
import com.example.dataplatform.rag.domain.internal.RagBlockSplitFailure;
import com.example.dataplatform.rag.domain.internal.RagBlockSplitResult;
import com.example.dataplatform.rag.domain.internal.RagMarkdownBlock;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

public final class RagMarkdownTableSplitter {
    private static final RagBlockSplitStrategy STRATEGY = RagBlockSplitStrategy.TABLE_ROWS_WITH_HEADER;
    private final RagTokenCounter tokenCounter;

    public RagMarkdownTableSplitter(RagTokenCounter tokenCounter) {
        this.tokenCounter = Objects.requireNonNull(tokenCounter, "tokenCounter must not be null");
    }

    public RagBlockSplitResult split(String documentId,
                                     String sectionId,
                                     String titleContext,
                                     RagMarkdownBlock block,
                                     int maxTokens) {
        List<Line> lines = lines(block.rawMarkdown());
        if (lines.size() < 3) {
            return failure(documentId, sectionId, titleContext, block, maxTokens,
                    RagBlockSplitFailureReason.MALFORMED_STRUCTURE,
                    "A Markdown table needs a header, delimiter and at least one data row");
        }
        String header = lines.get(0).text() + lines.get(1).text();
        if (count(titleContext + header) > maxTokens) {
            return failure(documentId, sectionId, titleContext, block, maxTokens,
                    RagBlockSplitFailureReason.STRUCTURAL_CONTEXT_EXCEEDS_LIMIT,
                    "The repeated table header exceeds the chunk limit");
        }

        List<Range> ranges = new ArrayList<>();
        int startLine = 0;
        for (int index = 2; index < lines.size(); index++) {
            int candidateStart = ranges.isEmpty() && startLine == 0 ? 0 : startLine;
            String prefix = candidateStart == 0 ? "" : header;
            String raw = join(lines, candidateStart, index + 1);
            if (count(titleContext + prefix + raw) <= maxTokens) {
                continue;
            }
            if (index == 2 || index == startLine) {
                return failure(documentId, sectionId, titleContext, block, maxTokens,
                        RagBlockSplitFailureReason.ATOMIC_PART_EXCEEDS_LIMIT,
                        "A single table row with the repeated header exceeds the chunk limit");
            }
            ranges.add(new Range(candidateStart, index));
            startLine = index;
            if (count(titleContext + header + lines.get(index).text()) > maxTokens) {
                return failure(documentId, sectionId, titleContext, block, maxTokens,
                        RagBlockSplitFailureReason.ATOMIC_PART_EXCEEDS_LIMIT,
                        "A single table row with the repeated header exceeds the chunk limit");
            }
        }
        ranges.add(new Range(ranges.isEmpty() ? 0 : startLine, lines.size()));
        return success(block, titleContext, header, lines, ranges);
    }

    private RagBlockSplitResult success(RagMarkdownBlock block,
                                        String titleContext,
                                        String header,
                                        List<Line> lines,
                                        List<Range> ranges) {
        List<RagBlockFragment> fragments = new ArrayList<>();
        for (int index = 0; index < ranges.size(); index++) {
            Range range = ranges.get(index);
            String raw = join(lines, range.startLine(), range.endLine());
            String prefix = range.startLine() == 0 ? "" : header;
            int relativeStart = lines.get(range.startLine()).startOffset();
            int relativeEnd = lines.get(range.endLine() - 1).endOffset();
            fragments.add(new RagBlockFragment(
                    stableId(block.blockId(), index, relativeStart, relativeEnd, STRATEGY),
                    block.blockId(), index, ranges.size(), block.type(), STRATEGY,
                    block.startOffset() + relativeStart,
                    block.startOffset() + relativeEnd,
                    raw, prefix, "", count(titleContext + prefix + raw)
            ));
        }
        return RagBlockSplitResult.success(fragments);
    }

    private RagBlockSplitResult failure(String documentId,
                                        String sectionId,
                                        String titleContext,
                                        RagMarkdownBlock block,
                                        int maxTokens,
                                        RagBlockSplitFailureReason reason,
                                        String detail) {
        return RagBlockSplitResult.failed(new RagBlockSplitFailure(
                documentId, sectionId, block.blockId(), block.type(), STRATEGY, reason,
                count(titleContext + block.rawMarkdown()), maxTokens, detail));
    }

    private List<Line> lines(String value) {
        List<Line> result = new ArrayList<>();
        int start = 0;
        for (int index = 0; index < value.length(); index++) {
            if (value.charAt(index) == '\n') {
                result.add(new Line(start, index + 1, value.substring(start, index + 1)));
                start = index + 1;
            }
        }
        if (start < value.length()) {
            result.add(new Line(start, value.length(), value.substring(start)));
        }
        return result;
    }

    private String join(List<Line> lines, int start, int end) {
        return lines.subList(start, end).stream().map(Line::text).reduce("", String::concat);
    }

    private int count(String text) {
        return tokenCounter.count(text, RagEmbeddingInputType.DOCUMENT).tokenCount();
    }

    private String stableId(Object... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Object part : parts) {
                digest.update((byte) 0);
                digest.update(String.valueOf(part).getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record Line(int startOffset, int endOffset, String text) {
    }

    private record Range(int startLine, int endLine) {
    }
}

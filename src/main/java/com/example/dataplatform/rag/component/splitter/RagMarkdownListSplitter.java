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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class RagMarkdownListSplitter {
    private static final RagBlockSplitStrategy STRATEGY = RagBlockSplitStrategy.LIST_TOP_LEVEL_ITEMS;
    private static final Pattern LIST_MARKER = Pattern.compile("^(\\s*)(?:[-+*]|\\d+[.)])\\s+.*(?:\\r?\\n|$)");
    private final RagTokenCounter tokenCounter;

    public RagMarkdownListSplitter(RagTokenCounter tokenCounter) {
        this.tokenCounter = Objects.requireNonNull(tokenCounter, "tokenCounter must not be null");
    }

    public RagBlockSplitResult split(String documentId,
                                     String sectionId,
                                     String titleContext,
                                     RagMarkdownBlock block,
                                     int maxTokens) {
        List<Line> lines = lines(block.rawMarkdown());
        if (lines.isEmpty()) {
            return failure(documentId, sectionId, titleContext, block, maxTokens,
                    RagBlockSplitFailureReason.MALFORMED_STRUCTURE,
                    "The list has no lines");
        }
        Matcher first = LIST_MARKER.matcher(lines.getFirst().text());
        if (!first.matches()) {
            return failure(documentId, sectionId, titleContext, block, maxTokens,
                    RagBlockSplitFailureReason.MALFORMED_STRUCTURE,
                    "The list does not start with a list item");
        }
        int topLevelIndent = indentationWidth(first.group(1));
        List<Integer> starts = new ArrayList<>();
        for (int index = 0; index < lines.size(); index++) {
            Matcher matcher = LIST_MARKER.matcher(lines.get(index).text());
            if (matcher.matches() && indentationWidth(matcher.group(1)) == topLevelIndent) {
                starts.add(index);
            }
        }
        if (starts.size() < 2) {
            return failure(documentId, sectionId, titleContext, block, maxTokens,
                    RagBlockSplitFailureReason.ATOMIC_PART_EXCEEDS_LIMIT,
                    "The oversized list has only one top-level item");
        }

        List<Range> items = new ArrayList<>();
        for (int index = 0; index < starts.size(); index++) {
            items.add(new Range(starts.get(index),
                    index + 1 < starts.size() ? starts.get(index + 1) : lines.size()));
        }
        List<Range> partitions = partition(titleContext, lines, items, maxTokens);
        if (partitions == null || partitions.size() < 2) {
            return failure(documentId, sectionId, titleContext, block, maxTokens,
                    RagBlockSplitFailureReason.ATOMIC_PART_EXCEEDS_LIMIT,
                    "A top-level list item with its nested content exceeds the chunk limit");
        }
        return success(block, titleContext, lines, partitions);
    }

    private List<Range> partition(String titleContext,
                                  List<Line> lines,
                                  List<Range> items,
                                  int maxTokens) {
        List<Range> result = new ArrayList<>();
        int start = 0;
        for (int index = 0; index < items.size(); index++) {
            Range candidate = new Range(items.get(start).startLine(), items.get(index).endLine());
            if (count(titleContext + join(lines, candidate.startLine(), candidate.endLine())) <= maxTokens) {
                continue;
            }
            if (index == start) {
                return null;
            }
            result.add(new Range(items.get(start).startLine(), items.get(index - 1).endLine()));
            start = index;
            if (count(titleContext + join(lines, items.get(index).startLine(), items.get(index).endLine()))
                    > maxTokens) {
                return null;
            }
        }
        result.add(new Range(items.get(start).startLine(), items.getLast().endLine()));
        return result;
    }

    private RagBlockSplitResult success(RagMarkdownBlock block,
                                        String titleContext,
                                        List<Line> lines,
                                        List<Range> partitions) {
        List<RagBlockFragment> fragments = new ArrayList<>();
        for (int index = 0; index < partitions.size(); index++) {
            Range range = partitions.get(index);
            int relativeStart = lines.get(range.startLine()).startOffset();
            int relativeEnd = lines.get(range.endLine() - 1).endOffset();
            String raw = block.rawMarkdown().substring(relativeStart, relativeEnd);
            fragments.add(new RagBlockFragment(
                    stableId(block.blockId(), index, relativeStart, relativeEnd, STRATEGY),
                    block.blockId(), index, partitions.size(), block.type(), STRATEGY,
                    block.startOffset() + relativeStart, block.startOffset() + relativeEnd,
                    raw, "", "", count(titleContext + raw)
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

    private int indentationWidth(String indentation) {
        int width = 0;
        for (int index = 0; index < indentation.length(); index++) {
            width += indentation.charAt(index) == '\t' ? 4 : 1;
        }
        return width;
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

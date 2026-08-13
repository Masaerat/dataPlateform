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

public final class RagFencedCodeSplitter {
    private static final Pattern OPENING_FENCE = Pattern.compile("^[ ]{0,3}(`{3,}|~{3,})[^\\r\\n]*(?:\\r?\\n|$)");
    private final RagTokenCounter tokenCounter;

    public RagFencedCodeSplitter(RagTokenCounter tokenCounter) {
        this.tokenCounter = Objects.requireNonNull(tokenCounter, "tokenCounter must not be null");
    }

    public RagBlockSplitResult split(String documentId,
                                     String sectionId,
                                     String titleContext,
                                     RagMarkdownBlock block,
                                     int maxTokens) {
        String raw = block.rawMarkdown();
        Matcher openingMatcher = OPENING_FENCE.matcher(raw);
        if (!openingMatcher.find()) {
            return failure(documentId, sectionId, titleContext, block, maxTokens,
                    RagBlockSplitStrategy.FENCED_CODE_LINES,
                    RagBlockSplitFailureReason.MALFORMED_STRUCTURE,
                    "The fenced code block has no valid opening fence");
        }
        String opening = raw.substring(0, openingMatcher.end());
        char marker = openingMatcher.group(1).charAt(0);
        int minimumFenceLength = openingMatcher.group(1).length();
        List<Line> lines = lines(raw);
        int closingLine = findClosingLine(lines, marker, minimumFenceLength);
        if (closingLine < 1) {
            return failure(documentId, sectionId, titleContext, block, maxTokens,
                    RagBlockSplitStrategy.FENCED_CODE_LINES,
                    RagBlockSplitFailureReason.MALFORMED_STRUCTURE,
                    "The fenced code block has no matching closing fence");
        }
        String closing = raw.substring(lines.get(closingLine).startOffset());
        if (count(titleContext + opening + closing) > maxTokens) {
            return failure(documentId, sectionId, titleContext, block, maxTokens,
                    RagBlockSplitStrategy.FENCED_CODE_LINES,
                    RagBlockSplitFailureReason.STRUCTURAL_CONTEXT_EXCEEDS_LIMIT,
                    "The repeated opening and closing fences exceed the chunk limit");
        }

        List<Range> blankLineGroups = blankLineGroups(lines, 1, closingLine);
        List<Range> partitions = partition(titleContext, opening, closing, lines, blankLineGroups, maxTokens);
        RagBlockSplitStrategy strategy = RagBlockSplitStrategy.FENCED_CODE_BLANK_LINE_GROUPS;
        if (partitions == null) {
            List<Range> codeLines = new ArrayList<>();
            for (int index = 1; index < closingLine; index++) {
                codeLines.add(new Range(index, index + 1));
            }
            partitions = partition(titleContext, opening, closing, lines, codeLines, maxTokens);
            strategy = RagBlockSplitStrategy.FENCED_CODE_LINES;
        }
        if (partitions == null || partitions.size() < 2) {
            return failure(documentId, sectionId, titleContext, block, maxTokens, strategy,
                    RagBlockSplitFailureReason.ATOMIC_PART_EXCEEDS_LIMIT,
                    "A single code line with the repeated fences exceeds the chunk limit");
        }
        return success(block, titleContext, opening, closing, lines, partitions, strategy);
    }

    private List<Range> partition(String titleContext,
                                  String opening,
                                  String closing,
                                  List<Line> lines,
                                  List<Range> units,
                                  int maxTokens) {
        if (units.isEmpty()) {
            return null;
        }
        List<Range> result = new ArrayList<>();
        int start = 0;
        for (int index = 0; index < units.size(); index++) {
            Range candidate = new Range(units.get(start).startLine(), units.get(index).endLine());
            String body = join(lines, candidate.startLine(), candidate.endLine());
            if (count(titleContext + opening + body + closing) <= maxTokens) {
                continue;
            }
            if (index == start) {
                return null;
            }
            result.add(new Range(units.get(start).startLine(), units.get(index - 1).endLine()));
            start = index;
            String atomic = join(lines, units.get(index).startLine(), units.get(index).endLine());
            if (count(titleContext + opening + atomic + closing) > maxTokens) {
                return null;
            }
        }
        result.add(new Range(units.get(start).startLine(), units.getLast().endLine()));
        return result;
    }

    private RagBlockSplitResult success(RagMarkdownBlock block,
                                        String titleContext,
                                        String opening,
                                        String closing,
                                        List<Line> lines,
                                        List<Range> partitions,
                                        RagBlockSplitStrategy strategy) {
        List<RagBlockFragment> fragments = new ArrayList<>();
        for (int index = 0; index < partitions.size(); index++) {
            Range range = partitions.get(index);
            int relativeStart = index == 0 ? 0 : lines.get(range.startLine()).startOffset();
            int relativeEnd = index == partitions.size() - 1
                    ? block.rawMarkdown().length()
                    : lines.get(range.endLine() - 1).endOffset();
            String raw = block.rawMarkdown().substring(relativeStart, relativeEnd);
            String prefix = index == 0 ? "" : opening;
            String suffix = index == partitions.size() - 1 ? "" : closing;
            fragments.add(new RagBlockFragment(
                    stableId(block.blockId(), index, relativeStart, relativeEnd, strategy),
                    block.blockId(), index, partitions.size(), block.type(), strategy,
                    block.startOffset() + relativeStart, block.startOffset() + relativeEnd,
                    raw, prefix, suffix, count(titleContext + prefix + raw + suffix)
            ));
        }
        return RagBlockSplitResult.success(fragments);
    }

    private List<Range> blankLineGroups(List<Line> lines, int start, int end) {
        List<Range> groups = new ArrayList<>();
        int groupStart = start;
        for (int index = start; index < end; index++) {
            if (lines.get(index).text().isBlank() && index + 1 < end) {
                groups.add(new Range(groupStart, index + 1));
                groupStart = index + 1;
            }
        }
        if (groupStart < end) {
            groups.add(new Range(groupStart, end));
        }
        return groups;
    }

    private int findClosingLine(List<Line> lines, char marker, int minimumLength) {
        Pattern closing = Pattern.compile("^[ ]{0,3}" + Pattern.quote(String.valueOf(marker))
                + "{" + minimumLength + ",}[ \\t]*(?:\\r?\\n|$)");
        for (int index = lines.size() - 1; index >= 1; index--) {
            if (closing.matcher(lines.get(index).text()).matches()) {
                return index;
            }
        }
        return -1;
    }

    private RagBlockSplitResult failure(String documentId,
                                        String sectionId,
                                        String titleContext,
                                        RagMarkdownBlock block,
                                        int maxTokens,
                                        RagBlockSplitStrategy strategy,
                                        RagBlockSplitFailureReason reason,
                                        String detail) {
        return RagBlockSplitResult.failed(new RagBlockSplitFailure(
                documentId, sectionId, block.blockId(), block.type(), strategy, reason,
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

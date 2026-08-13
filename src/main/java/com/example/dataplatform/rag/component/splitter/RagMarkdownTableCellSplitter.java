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
import java.util.Locale;
import java.util.Objects;

public final class RagMarkdownTableCellSplitter {
    private static final RagBlockSplitStrategy STRATEGY =
            RagBlockSplitStrategy.TABLE_CELL_SAFE_BOUNDARIES;
    private final RagTokenCounter tokenCounter;

    public RagMarkdownTableCellSplitter(RagTokenCounter tokenCounter) {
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

        List<FragmentPlan> plans = new ArrayList<>();
        for (int lineIndex = 2; lineIndex < lines.size(); lineIndex++) {
            Line line = lines.get(lineIndex);
            String repeatedPrefix = lineIndex == 2 ? "" : header;
            int rawStart = lineIndex == 2 ? 0 : line.startOffset();
            if (count(titleContext + repeatedPrefix
                    + block.rawMarkdown().substring(rawStart, line.endOffset())) <= maxTokens) {
                plans.add(new FragmentPlan(rawStart, line.endOffset(), repeatedPrefix, ""));
                continue;
            }

            List<Cell> cells = cells(line);
            Cell target = selectTargetCell(titleContext, header, line, cells, maxTokens);
            if (target == null) {
                return failure(documentId, sectionId, titleContext, block, maxTokens,
                        RagBlockSplitFailureReason.ATOMIC_PART_EXCEEDS_LIMIT,
                        "No table cell can be isolated within the chunk limit");
            }
            List<Integer> boundaries = safeBoundaries(line.text(), target.contentStart(), target.contentEnd());
            List<Range> parts = splitCell(titleContext, header, line, target, boundaries, maxTokens);
            if (parts.isEmpty()) {
                return failure(documentId, sectionId, titleContext, block, maxTokens,
                        RagBlockSplitFailureReason.ATOMIC_PART_EXCEEDS_LIMIT,
                        "The oversized table cell has no safe boundary within the chunk limit");
            }
            addCellPlans(plans, header, line, target, parts, lineIndex == 2);
        }
        return success(block, titleContext, plans);
    }

    private Cell selectTargetCell(String titleContext,
                                  String header,
                                  Line line,
                                  List<Cell> cells,
                                  int maxTokens) {
        Cell selected = null;
        int selectedLength = -1;
        for (Cell cell : cells) {
            String contextOnly = header
                    + line.text().substring(0, cell.contentStart())
                    + line.text().substring(cell.contentEnd());
            if (count(titleContext + contextOnly) <= maxTokens
                    && cell.contentEnd() - cell.contentStart() > selectedLength) {
                selected = cell;
                selectedLength = cell.contentEnd() - cell.contentStart();
            }
        }
        return selected;
    }

    private List<Range> splitCell(String titleContext,
                                  String header,
                                  Line line,
                                  Cell target,
                                  List<Integer> boundaries,
                                  int maxTokens) {
        List<Range> parts = new ArrayList<>();
        int start = target.contentStart();
        while (start < target.contentEnd()) {
            int end = -1;
            for (int boundary : boundaries) {
                if (boundary <= start) {
                    continue;
                }
                if (count(titleContext + header
                        + line.text().substring(0, target.contentStart())
                        + line.text().substring(start, boundary)
                        + line.text().substring(target.contentEnd())) <= maxTokens) {
                    end = boundary;
                } else {
                    break;
                }
            }
            if (end <= start) {
                return List.of();
            }
            parts.add(new Range(start, end));
            start = end;
        }
        return List.copyOf(parts);
    }

    private void addCellPlans(List<FragmentPlan> plans,
                              String header,
                              Line line,
                              Cell target,
                              List<Range> parts,
                              boolean firstDataRow) {
        String rowPrefix = line.text().substring(0, target.contentStart());
        String rowSuffix = line.text().substring(target.contentEnd());
        for (int index = 0; index < parts.size(); index++) {
            Range part = parts.get(index);
            boolean firstPart = index == 0;
            boolean lastPart = index == parts.size() - 1;
            int rawStart = firstPart
                    ? (firstDataRow ? 0 : line.startOffset())
                    : line.startOffset() + part.startOffset();
            int rawEnd = lastPart
                    ? line.endOffset()
                    : line.startOffset() + part.endOffset();
            String prefix = firstPart
                    ? (firstDataRow ? "" : header)
                    : header + rowPrefix;
            String suffix = lastPart ? "" : rowSuffix;
            plans.add(new FragmentPlan(rawStart, rawEnd, prefix, suffix));
        }
    }

    private RagBlockSplitResult success(RagMarkdownBlock block,
                                        String titleContext,
                                        List<FragmentPlan> plans) {
        if (plans.size() <= 1) {
            throw new IllegalStateException("Table cell fallback must create multiple fragments");
        }
        List<RagBlockFragment> fragments = new ArrayList<>(plans.size());
        for (int index = 0; index < plans.size(); index++) {
            FragmentPlan plan = plans.get(index);
            String raw = block.rawMarkdown().substring(plan.startOffset(), plan.endOffset());
            fragments.add(new RagBlockFragment(
                    stableId(block.blockId(), index, plan.startOffset(), plan.endOffset(), STRATEGY),
                    block.blockId(), index, plans.size(), block.type(), STRATEGY,
                    block.startOffset() + plan.startOffset(),
                    block.startOffset() + plan.endOffset(),
                    raw, plan.embeddingPrefix(), plan.embeddingSuffix(),
                    count(titleContext + plan.embeddingPrefix() + raw + plan.embeddingSuffix())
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

    private List<Integer> safeBoundaries(String line, int start, int end) {
        List<Integer> result = new ArrayList<>();
        int htmlDepth = 0;
        int codeFenceLength = 0;
        int linkLabelDepth = 0;
        int linkDestinationDepth = 0;
        for (int index = start; index < end; index++) {
            char current = line.charAt(index);
            if (current == '\\') {
                index++;
                continue;
            }
            if (current == '<' && codeFenceLength == 0 && linkDestinationDepth == 0) {
                int close = line.indexOf('>', index + 1);
                if (close < 0 || close >= end) {
                    return List.of();
                }
                String tag = line.substring(index + 1, close).trim();
                htmlDepth = updateHtmlDepth(htmlDepth, tag);
                if (htmlDepth < 0) {
                    return List.of();
                }
                index = close;
                continue;
            }
            if (current == '`' && htmlDepth == 0 && linkDestinationDepth == 0) {
                int run = repeatedCharacters(line, index, '`');
                codeFenceLength = codeFenceLength == 0 ? run
                        : codeFenceLength == run ? 0 : codeFenceLength;
                index += run - 1;
                continue;
            }
            if (codeFenceLength == 0 && htmlDepth == 0) {
                if (current == '[' && linkDestinationDepth == 0) {
                    linkLabelDepth++;
                } else if (current == ']' && linkLabelDepth > 0) {
                    linkLabelDepth--;
                    if (linkLabelDepth == 0 && index + 1 < end && line.charAt(index + 1) == '(') {
                        linkDestinationDepth = 1;
                        index++;
                        continue;
                    }
                } else if (linkDestinationDepth > 0) {
                    if (current == '(') {
                        linkDestinationDepth++;
                    } else if (current == ')') {
                        linkDestinationDepth--;
                    }
                }
            }
            if (htmlDepth == 0 && codeFenceLength == 0
                    && linkLabelDepth == 0 && linkDestinationDepth == 0
                    && isBoundary(current)) {
                result.add(index + 1);
            }
        }
        if (htmlDepth != 0 || codeFenceLength != 0
                || linkLabelDepth != 0 || linkDestinationDepth != 0) {
            return List.of();
        }
        if (result.isEmpty() || result.getLast() != end) {
            result.add(end);
        }
        return List.copyOf(result);
    }

    private int updateHtmlDepth(int currentDepth, String tag) {
        String normalized = tag.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("!") || normalized.startsWith("?")
                || normalized.endsWith("/") || isVoidElement(normalized)) {
            return currentDepth;
        }
        if (normalized.startsWith("/")) {
            return currentDepth == 0 ? -1 : currentDepth - 1;
        }
        return currentDepth + 1;
    }

    private boolean isVoidElement(String tag) {
        String name = tag.split("\\s", 2)[0];
        return switch (name) {
            case "area", "base", "br", "col", "embed", "hr", "img", "input",
                    "link", "meta", "param", "source", "track", "wbr" -> true;
            default -> false;
        };
    }

    private int repeatedCharacters(String value, int start, char expected) {
        int end = start;
        while (end < value.length() && value.charAt(end) == expected) {
            end++;
        }
        return end - start;
    }

    private boolean isBoundary(char value) {
        return Character.isWhitespace(value)
                || value == '.' || value == ';' || value == '!' || value == '?'
                || value == '。' || value == '；' || value == '！' || value == '？';
    }

    private List<Cell> cells(Line line) {
        List<Integer> delimiters = new ArrayList<>();
        int codeFenceLength = 0;
        boolean inHtmlTag = false;
        int linkLabelDepth = 0;
        int linkDestinationDepth = 0;
        for (int index = 0; index < line.text().length(); index++) {
            char current = line.text().charAt(index);
            if (current == '\\') {
                index++;
                continue;
            }
            if (current == '<' && codeFenceLength == 0 && linkDestinationDepth == 0) {
                inHtmlTag = true;
            } else if (current == '>' && inHtmlTag) {
                inHtmlTag = false;
            } else if (current == '`' && !inHtmlTag && linkDestinationDepth == 0) {
                int run = repeatedCharacters(line.text(), index, '`');
                codeFenceLength = codeFenceLength == 0 ? run
                        : codeFenceLength == run ? 0 : codeFenceLength;
                index += run - 1;
            } else if (codeFenceLength == 0 && !inHtmlTag && current == '['
                    && linkDestinationDepth == 0) {
                linkLabelDepth++;
            } else if (codeFenceLength == 0 && !inHtmlTag && current == ']'
                    && linkLabelDepth > 0) {
                linkLabelDepth--;
                if (linkLabelDepth == 0 && index + 1 < line.text().length()
                        && line.text().charAt(index + 1) == '(') {
                    linkDestinationDepth = 1;
                    index++;
                }
            } else if (codeFenceLength == 0 && !inHtmlTag && linkDestinationDepth > 0) {
                if (current == '(') {
                    linkDestinationDepth++;
                } else if (current == ')') {
                    linkDestinationDepth--;
                }
            } else if (current == '|' && codeFenceLength == 0 && !inHtmlTag
                    && linkLabelDepth == 0 && linkDestinationDepth == 0) {
                delimiters.add(index);
            }
        }
        if (inHtmlTag || codeFenceLength != 0 || linkLabelDepth != 0
                || linkDestinationDepth != 0 || delimiters.isEmpty()) {
            return List.of();
        }

        int contentEnd = line.text().length();
        while (contentEnd > 0 && (line.text().charAt(contentEnd - 1) == '\n'
                || line.text().charAt(contentEnd - 1) == '\r')) {
            contentEnd--;
        }
        List<Cell> result = new ArrayList<>();
        int start = 0;
        for (int delimiter : delimiters) {
            if (delimiter > start) {
                result.add(new Cell(start, delimiter));
            }
            start = delimiter + 1;
        }
        if (start < contentEnd) {
            result.add(new Cell(start, contentEnd));
        }
        return List.copyOf(result);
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

    private record Cell(int contentStart, int contentEnd) {
    }

    private record Range(int startOffset, int endOffset) {
    }

    private record FragmentPlan(int startOffset,
                                int endOffset,
                                String embeddingPrefix,
                                String embeddingSuffix) {
    }
}

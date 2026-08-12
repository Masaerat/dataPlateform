package com.example.dataplatform.rag.component;

import com.example.dataplatform.rag.domain.enums.RagMarkdownBlockType;
import com.example.dataplatform.rag.domain.internal.RagCanonicalDocument;
import com.example.dataplatform.rag.domain.internal.RagMarkdownBlock;
import com.example.dataplatform.rag.domain.internal.RagMarkdownSection;
import com.example.dataplatform.rag.domain.internal.RagSegmentationResult;
import com.example.dataplatform.rag.domain.internal.RagSegmentedDocument;
import com.vladsch.flexmark.ast.BlockQuote;
import com.vladsch.flexmark.ast.BulletList;
import com.vladsch.flexmark.ast.FencedCodeBlock;
import com.vladsch.flexmark.ast.Heading;
import com.vladsch.flexmark.ast.HtmlBlock;
import com.vladsch.flexmark.ast.HtmlCommentBlock;
import com.vladsch.flexmark.ast.IndentedCodeBlock;
import com.vladsch.flexmark.ast.OrderedList;
import com.vladsch.flexmark.ast.Paragraph;
import com.vladsch.flexmark.ast.ThematicBreak;
import com.vladsch.flexmark.ext.tables.TableBlock;
import com.vladsch.flexmark.ext.tables.TablesExtension;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.ast.Node;
import com.vladsch.flexmark.util.data.MutableDataSet;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

public final class RagMarkdownSegmenter {
    private static final Comparator<RagCanonicalDocument> DOCUMENT_ORDER = Comparator
            .comparing(RagCanonicalDocument::documentId)
            .thenComparing(RagCanonicalDocument::normalizedMarkdown);

    private final Parser parser;

    public RagMarkdownSegmenter() {
        MutableDataSet options = new MutableDataSet();
        options.set(Parser.EXTENSIONS, List.of(TablesExtension.create()));
        this.parser = Parser.builder(options).build();
    }

    public RagSegmentationResult segment(List<RagCanonicalDocument> canonicalDocuments) {
        Objects.requireNonNull(canonicalDocuments, "canonicalDocuments must not be null");
        if (canonicalDocuments.isEmpty()) {
            return new RagSegmentationResult(List.of(), 0, 0, 0, 0);
        }

        List<RagSegmentedDocument> documents = canonicalDocuments.stream()
                .peek(document -> Objects.requireNonNull(document,
                        "canonicalDocuments must not contain null elements"))
                .sorted(DOCUMENT_ORDER)
                .map(this::segmentDocument)
                .toList();
        int sections = documents.stream().mapToInt(document -> document.sections().size()).sum();
        int blocks = documents.stream()
                .flatMap(document -> document.sections().stream())
                .mapToInt(section -> section.blocks().size())
                .sum();
        return new RagSegmentationResult(
                documents,
                canonicalDocuments.size(),
                documents.size(),
                sections,
                blocks
        );
    }

    private RagSegmentedDocument segmentDocument(RagCanonicalDocument document) {
        String markdown = document.normalizedMarkdown();
        Node parsed = parser.parse(markdown);
        List<Node> topLevelBlocks = directChildren(parsed);
        List<SectionBoundary> boundaries = sectionBoundaries(markdown, topLevelBlocks);
        List<RagMarkdownSection> sections = new ArrayList<>(boundaries.size());
        for (int index = 0; index < boundaries.size(); index++) {
            SectionBoundary boundary = boundaries.get(index);
            int endOffset = index + 1 < boundaries.size()
                    ? boundaries.get(index + 1).startOffset()
                    : markdown.length();
            sections.add(toSection(document, index, boundary, endOffset, topLevelBlocks));
        }
        return new RagSegmentedDocument(document, sections);
    }

    private List<SectionBoundary> sectionBoundaries(String markdown, List<Node> blocks) {
        List<SectionBoundary> boundaries = new ArrayList<>();
        List<HeadingEntry> headingStack = new ArrayList<>();
        List<Heading> headings = blocks.stream()
                .filter(Heading.class::isInstance)
                .map(Heading.class::cast)
                .toList();
        if (headings.isEmpty()) {
            return List.of(new SectionBoundary(0, List.of()));
        }
        if (headings.getFirst().getStartOffset() > 0) {
            boundaries.add(new SectionBoundary(0, List.of()));
        }
        for (Heading heading : headings) {
            while (!headingStack.isEmpty()
                    && headingStack.getLast().level() >= heading.getLevel()) {
                headingStack.removeLast();
            }
            headingStack.add(new HeadingEntry(heading.getLevel(), heading.getText().toString().trim()));
            boundaries.add(new SectionBoundary(
                    heading.getStartOffset(),
                    headingStack.stream().map(HeadingEntry::text).toList()
            ));
        }
        if (boundaries.isEmpty()) {
            boundaries.add(new SectionBoundary(0, List.of()));
        }
        return boundaries;
    }

    private RagMarkdownSection toSection(RagCanonicalDocument document,
                                         int sectionIndex,
                                         SectionBoundary boundary,
                                         int endOffset,
                                         List<Node> topLevelBlocks) {
        int startOffset = boundary.startOffset();
        String rawMarkdown = document.normalizedMarkdown().substring(startOffset, endOffset);
        String sectionId = stableId("section", document.documentId(), startOffset, endOffset);
        List<Node> sectionNodes = topLevelBlocks.stream()
                .filter(node -> node.getStartOffset() >= startOffset && node.getStartOffset() < endOffset)
                .toList();
        List<RagMarkdownBlock> blocks = toBlocks(
                document.normalizedMarkdown(), sectionId, startOffset, endOffset, sectionNodes);
        return new RagMarkdownSection(
                sectionId,
                document.documentId(),
                sectionIndex,
                boundary.headingPath(),
                startOffset,
                endOffset,
                rawMarkdown,
                blocks
        );
    }

    private List<RagMarkdownBlock> toBlocks(String markdown,
                                            String sectionId,
                                            int sectionStart,
                                            int sectionEnd,
                                            List<Node> nodes) {
        List<RagMarkdownBlock> blocks = new ArrayList<>();
        int cursor = sectionStart;
        for (Node node : nodes) {
            int nodeStart = Math.max(cursor, node.getStartOffset());
            int nodeEnd = Math.min(sectionEnd, node.getEndOffset());
            if (cursor < nodeStart) {
                addBlock(blocks, markdown, sectionId, gapType(markdown, cursor, nodeStart), cursor, nodeStart);
            }
            if (nodeStart < nodeEnd) {
                addBlock(blocks, markdown, sectionId, blockType(node), nodeStart, nodeEnd);
                cursor = nodeEnd;
            }
        }
        if (cursor < sectionEnd) {
            addBlock(blocks, markdown, sectionId, gapType(markdown, cursor, sectionEnd), cursor, sectionEnd);
        }
        return List.copyOf(blocks);
    }

    private void addBlock(List<RagMarkdownBlock> blocks,
                          String markdown,
                          String sectionId,
                          RagMarkdownBlockType type,
                          int startOffset,
                          int endOffset) {
        int blockIndex = blocks.size();
        blocks.add(new RagMarkdownBlock(
                stableId("block", sectionId, blockIndex, startOffset, endOffset),
                blockIndex,
                type,
                startOffset,
                endOffset,
                markdown.substring(startOffset, endOffset)
        ));
    }

    private RagMarkdownBlockType gapType(String markdown, int startOffset, int endOffset) {
        return markdown.substring(startOffset, endOffset).isBlank()
                ? RagMarkdownBlockType.BLANK_LINES
                : RagMarkdownBlockType.OTHER;
    }

    private RagMarkdownBlockType blockType(Node node) {
        if (node instanceof Heading) {
            return RagMarkdownBlockType.HEADING;
        }
        if (node instanceof Paragraph) {
            return RagMarkdownBlockType.PARAGRAPH;
        }
        if (node instanceof BulletList || node instanceof OrderedList) {
            return RagMarkdownBlockType.LIST;
        }
        if (node instanceof BlockQuote) {
            return RagMarkdownBlockType.BLOCK_QUOTE;
        }
        if (node instanceof TableBlock) {
            return RagMarkdownBlockType.TABLE;
        }
        if (node instanceof FencedCodeBlock) {
            return RagMarkdownBlockType.FENCED_CODE;
        }
        if (node instanceof IndentedCodeBlock) {
            return RagMarkdownBlockType.INDENTED_CODE;
        }
        if (node instanceof HtmlBlock || node instanceof HtmlCommentBlock) {
            return RagMarkdownBlockType.HTML;
        }
        if (node instanceof ThematicBreak) {
            return RagMarkdownBlockType.THEMATIC_BREAK;
        }
        return RagMarkdownBlockType.OTHER;
    }

    private List<Node> directChildren(Node parent) {
        List<Node> children = new ArrayList<>();
        for (Node child = parent.getFirstChild(); child != null; child = child.getNext()) {
            children.add(child);
        }
        return children;
    }

    private String stableId(String kind, Object... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(kind.getBytes(StandardCharsets.UTF_8));
            for (Object part : parts) {
                digest.update((byte) 0);
                digest.update(String.valueOf(part).getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record SectionBoundary(int startOffset, List<String> headingPath) {
    }

    private record HeadingEntry(int level, String text) {
    }
}

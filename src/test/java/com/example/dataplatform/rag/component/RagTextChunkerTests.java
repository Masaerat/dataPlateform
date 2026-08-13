package com.example.dataplatform.rag.component;

import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.enums.RagBlockSplitFailureReason;
import com.example.dataplatform.rag.domain.enums.RagBlockSplitStrategy;
import com.example.dataplatform.rag.domain.enums.RagMarkdownBlockType;
import com.example.dataplatform.rag.domain.internal.RagCanonicalDocument;
import com.example.dataplatform.rag.domain.internal.RagChunkingOptions;
import com.example.dataplatform.rag.domain.internal.RagChunkingResult;
import com.example.dataplatform.rag.domain.internal.RagDocumentSource;
import com.example.dataplatform.rag.domain.internal.RagMarkdownBlock;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;
import com.example.dataplatform.rag.domain.internal.RagTokenCount;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagTextChunkerTests {
    @TempDir
    Path tempDirectory;

    private final RagMarkdownSegmenter segmenter = new RagMarkdownSegmenter();

    @Test
    void returnsEmptyResultForEmptySegmentation() {
        RagChunkingResult result = chunker(new RagChunkingOptions(60, 90, 20))
                .chunk(segmenter.segment(List.of()));

        assertThat(result.chunks()).isEmpty();
        assertThat(result.oversizedBlocks()).isEmpty();
        assertThat(result.inputDocuments()).isZero();
        assertThat(result.chunkedDocuments()).isZero();
    }

    @Test
    void chunksWithinSectionsAndKeepsTraceableContent() {
        String markdown = "# Alpha\n\n"
                + "First paragraph has enough text to stand alone.\n\n"
                + "Second paragraph also carries useful details.\n\n"
                + "## Beta\n\n"
                + "Third paragraph belongs to another section.\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(70, 105, 22)).chunk(segmented);

        assertThat(result.chunks()).hasSizeGreaterThanOrEqualTo(3);
        assertThat(result.chunks()).allSatisfy(chunk -> {
            assertThat(chunk.tokenCount()).isLessThanOrEqualTo(105);
            assertThat(chunk.embeddingText()).startsWith("Heading path: ");
            assertThat(chunk.rawMarkdown()).isEqualTo(markdown.substring(
                    chunk.startOffset(), chunk.endOffset()));
        });
        assertThat(result.chunks()).extracting(RagTextChunk::sectionIndex)
                .contains(0, 1);
        assertAllContentAccountedFor(segmented, result);
    }

    @Test
    void overlapReusesWholeBlocksWithoutExceedingLimits() {
        String markdown = "# Guide\n\n"
                + "Paragraph one has several words.\n\n"
                + "Paragraph two has several words.\n\n"
                + "Paragraph three has several words.\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(70, 110, 55)).chunk(segmented);

        assertThat(result.chunks()).hasSizeGreaterThan(1);
        RagTextChunk second = result.chunks().get(1);
        assertThat(second.overlapBlockIds()).isNotEmpty();
        assertThat(second.blockIds()).startsWith(second.overlapBlockIds().toArray(String[]::new));
        assertThat(second.overlapTokenCount()).isLessThanOrEqualTo(55);
        assertThat(second.tokenCount()).isLessThanOrEqualTo(110);
        Set<String> knownBlockIds = segmented.documents().getFirst().sections().getFirst().blocks().stream()
                .map(RagMarkdownBlock::blockId)
                .collect(Collectors.toSet());
        assertThat(second.overlapBlockIds()).isSubsetOf(knownBlockIds);
    }

    @Test
    void keepsTablesAndCodeBlocksWholeWhenTheyFit() {
        String markdown = "# Data\n\n"
                + "| Name | Value |\n| --- | --- |\n| mode | safe |\n\n"
                + "```java\nSystem.out.println(\"safe\");\n```\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(120, 180, 20)).chunk(segmented);

        assertThat(result.oversizedBlocks()).isEmpty();
        assertThat(result.chunks()).hasSize(1);
        List<RagMarkdownBlock> structuralBlocks = segmented.documents().getFirst().sections().getFirst().blocks()
                .stream()
                .filter(block -> block.type() == RagMarkdownBlockType.TABLE
                        || block.type() == RagMarkdownBlockType.FENCED_CODE)
                .toList();
        assertThat(result.chunks().getFirst().blockIds())
                .containsAll(structuralBlocks.stream().map(RagMarkdownBlock::blockId).toList());
    }

    @Test
    void reportsOversizedBlocksWithoutSilentlyTruncatingThem() {
        String largeParagraph = "x".repeat(160);
        String markdown = "# Large\n\n" + largeParagraph + "\n\nSmall tail.\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(60, 100, 20)).chunk(segmented);

        assertThat(result.oversizedBlocks()).hasSize(1);
        assertThat(result.splitFailures()).hasSize(1);
        assertThat(result.splitFailures().getFirst().reason())
                .isEqualTo(RagBlockSplitFailureReason.UNSUPPORTED_BLOCK_TYPE);
        assertThat(result.oversizedBlocks().getFirst().blockType())
                .isEqualTo(RagMarkdownBlockType.PARAGRAPH);
        assertThat(result.oversizedBlocks().getFirst().rawMarkdown()).isEqualTo(largeParagraph + "\n");
        assertThat(result.oversizedBlocks().getFirst().requiredTokens()).isGreaterThan(100);
        assertThat(result.chunks()).allSatisfy(chunk -> assertThat(chunk.rawMarkdown())
                .doesNotContain(largeParagraph));
        RagTextChunk tail = result.chunks().getLast();
        assertThat(tail.rawMarkdown()).isEqualTo("\nSmall tail.\n");
        assertThat(tail.overlapBlockIds()).isEmpty();
        assertAllContentAccountedFor(segmented, result);
    }

    @Test
    void splitsOversizedTableByRowsAndRepeatsHeaderOnlyForEmbedding() {
        String markdown = "# Data\n\n"
                + "| Name | Value |\n| --- | --- |\n"
                + "| alpha | " + "a".repeat(35) + " |\n"
                + "| beta | " + "b".repeat(35) + " |\n"
                + "| gamma | " + "c".repeat(35) + " |\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(100, 125, 20)).chunk(segmented);
        RagChunkingResult repeated = chunker(new RagChunkingOptions(100, 125, 20)).chunk(segmented);

        assertThat(repeated).isEqualTo(result);
        assertThat(result.oversizedBlocks()).isEmpty();
        assertThat(result.splitFailures()).isEmpty();
        List<RagTextChunk> fragments = chunksWithFragments(result);
        assertThat(fragments).hasSizeGreaterThan(1);
        assertThat(fragments).allSatisfy(chunk -> {
            assertThat(chunk.tokenCount()).isLessThanOrEqualTo(125);
            assertThat(chunk.blockFragments()).hasSize(1);
            assertThat(chunk.blockFragments().getFirst().splitStrategy())
                    .isEqualTo(RagBlockSplitStrategy.TABLE_ROWS_WITH_HEADER);
            assertThat(chunk.rawMarkdown()).isEqualTo(markdown.substring(
                    chunk.startOffset(), chunk.endOffset()));
        });
        assertThat(fragments.get(1).embeddingText()).contains("| Name | Value |");
        assertThat(fragments.get(1).rawMarkdown()).doesNotContain("| Name | Value |");
        assertFragmentCoverage(markdown, fragments);
    }

    @Test
    void splitsOversizedTableCellAtSafeBoundariesAndKeepsEmbeddingTableValid() {
        String longCell = String.join("; ",
                "<span>" + "a".repeat(28) + "</span>",
                "<span>" + "b".repeat(28) + "</span>",
                "<span>" + "c".repeat(28) + "</span>",
                "<span>" + "d".repeat(28) + "</span>");
        String markdown = "# Data\n\n| Name | Type | Detail |\n| --- | --- | --- |\n"
                + "| huge | design | " + longCell + " |\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(90, 145, 20)).chunk(segmented);
        RagChunkingResult repeated = chunker(new RagChunkingOptions(90, 145, 20)).chunk(segmented);

        assertThat(repeated).isEqualTo(result);
        assertThat(result.oversizedBlocks()).isEmpty();
        assertThat(result.splitFailures()).isEmpty();
        List<RagTextChunk> fragments = chunksWithFragments(result);
        assertThat(fragments).hasSizeGreaterThan(1).allSatisfy(chunk -> {
            assertThat(chunk.tokenCount()).isLessThanOrEqualTo(145);
            assertThat(chunk.blockFragments()).singleElement().satisfies(fragment -> assertThat(
                    fragment.splitStrategy()).isEqualTo(
                    RagBlockSplitStrategy.TABLE_CELL_SAFE_BOUNDARIES));
            assertThat(chunk.embeddingText()).contains("| Name | Type | Detail |")
                    .contains("| huge | design |");
            assertThat(count(chunk.embeddingText(), "<span>"))
                    .isEqualTo(count(chunk.embeddingText(), "</span>"));
        });
        assertFragmentCoverage(markdown, fragments);
    }

    @Test
    void keepsOffsetsContinuousAcrossNormalAndOversizedTableRows() {
        String longCell = "first sentence; second sentence; third sentence; ".repeat(6);
        String markdown = "# Data\n\n| Name | Detail |\n| --- | --- |\n"
                + "| small | short |\n"
                + "| huge | " + longCell + " |\n"
                + "| final | short |\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(90, 145, 20)).chunk(segmented);

        assertThat(result.oversizedBlocks()).isEmpty();
        assertThat(result.splitFailures()).isEmpty();
        List<RagTextChunk> fragments = chunksWithFragments(result);
        assertThat(fragments).hasSizeGreaterThan(2).allSatisfy(chunk ->
                assertThat(chunk.tokenCount()).isLessThanOrEqualTo(145));
        assertFragmentCoverage(markdown, fragments);
    }

    @Test
    void ignoresEscapedAndLinkDestinationPipesWhenFindingTableCells() {
        String longCell = "safe sentence; another sentence; final sentence; ".repeat(6);
        String markdown = "# Data\n\nName | Detail\n--- | ---\n"
                + "[source](https://example.test/a|b)\\|label | " + longCell + "\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(90, 145, 20)).chunk(segmented);

        assertThat(result.oversizedBlocks()).isEmpty();
        assertThat(result.splitFailures()).isEmpty();
        List<RagTextChunk> fragments = chunksWithFragments(result);
        assertThat(fragments).hasSizeGreaterThan(1).allSatisfy(chunk -> {
            assertThat(chunk.embeddingText()).contains("[source](https://example.test/a|b)\\|label");
            assertThat(chunk.tokenCount()).isLessThanOrEqualTo(145);
        });
        assertFragmentCoverage(markdown, fragments);
    }

    @Test
    void splitsOversizedFencedCodeAndKeepsFencesInEmbedding() {
        String markdown = "# Code\n\n```java\n"
                + "String first = \"" + "a".repeat(35) + "\";\n\n"
                + "String second = \"" + "b".repeat(35) + "\";\n\n"
                + "String third = \"" + "c".repeat(35) + "\";\n"
                + "```\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(100, 130, 20)).chunk(segmented);

        assertThat(result.oversizedBlocks()).isEmpty();
        List<RagTextChunk> fragments = chunksWithFragments(result);
        assertThat(fragments).hasSizeGreaterThan(1);
        assertThat(fragments).allSatisfy(chunk -> {
            assertThat(chunk.embeddingText()).contains("```java\n").endsWith("```");
            assertThat(chunk.blockFragments().getFirst().splitStrategy())
                    .isIn(RagBlockSplitStrategy.FENCED_CODE_BLANK_LINE_GROUPS,
                            RagBlockSplitStrategy.FENCED_CODE_LINES);
        });
        assertFragmentCoverage(markdown, fragments);
    }

    @Test
    void splitsOversizedListAtTopLevelItemsAndKeepsNestedContentTogether() {
        String markdown = "# Steps\n\n"
                + "- First " + "a".repeat(35) + "\n  - nested first\n"
                + "- Second " + "b".repeat(35) + "\n  continuation\n"
                + "- Third " + "c".repeat(35) + "\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(95, 120, 20)).chunk(segmented);

        assertThat(result.oversizedBlocks()).isEmpty();
        List<RagTextChunk> fragments = chunksWithFragments(result);
        assertThat(fragments).hasSizeGreaterThan(1);
        assertThat(fragments).allSatisfy(chunk -> assertThat(
                chunk.blockFragments().getFirst().splitStrategy())
                .isEqualTo(RagBlockSplitStrategy.LIST_TOP_LEVEL_ITEMS));
        assertThat(fragments.getFirst().rawMarkdown()).contains("nested first");
        assertFragmentCoverage(markdown, fragments);
    }

    @Test
    void diagnosesStructuredBlockWhoseAtomicPartStillExceedsLimit() {
        String markdown = "# Data\n\n| Name | Value |\n| --- | --- |\n| huge | "
                + "x".repeat(180) + " |\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(60, 100, 20)).chunk(segmented);

        assertThat(result.oversizedBlocks()).hasSize(1);
        assertThat(result.splitFailures()).hasSize(1);
        assertThat(result.splitFailures().getFirst().reason())
                .isEqualTo(RagBlockSplitFailureReason.ATOMIC_PART_EXCEEDS_LIMIT);
        assertThat(result.splitFailures().getFirst().attemptedStrategy())
                .isEqualTo(RagBlockSplitStrategy.TABLE_CELL_SAFE_BOUNDARIES);
        assertThat(result.chunks()).noneSatisfy(chunk -> assertThat(chunk.blockFragments()).isNotEmpty());
        assertAllContentAccountedFor(segmented, result);
    }

    @Test
    void rejectsOversizedTableCellWithUnclosedHtmlInsteadOfBreakingMarkup() {
        String markdown = "# Data\n\n| Name | Detail |\n| --- | --- |\n| huge | <span>"
                + "safe boundary ".repeat(18) + " |\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(90, 145, 20)).chunk(segmented);

        assertThat(result.oversizedBlocks()).hasSize(1);
        assertThat(result.splitFailures()).singleElement().satisfies(failure -> {
            assertThat(failure.reason()).isEqualTo(RagBlockSplitFailureReason.ATOMIC_PART_EXCEEDS_LIMIT);
            assertThat(failure.attemptedStrategy())
                    .isEqualTo(RagBlockSplitStrategy.TABLE_CELL_SAFE_BOUNDARIES);
        });
        assertAllContentAccountedFor(segmented, result);
    }

    @Test
    void rejectsOversizedTableCellWhoseHtmlClosesBeforeItOpens() {
        String markdown = "# Data\n\n| Name | Detail |\n| --- | --- |\n| huge | </span><span>"
                + "safe boundary ".repeat(18) + "</span> |\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(90, 145, 20)).chunk(segmented);

        assertThat(result.oversizedBlocks()).hasSize(1);
        assertThat(result.splitFailures()).singleElement().satisfies(failure -> {
            assertThat(failure.reason()).isEqualTo(RagBlockSplitFailureReason.ATOMIC_PART_EXCEEDS_LIMIT);
            assertThat(failure.attemptedStrategy())
                    .isEqualTo(RagBlockSplitStrategy.TABLE_CELL_SAFE_BOUNDARIES);
        });
        assertAllContentAccountedFor(segmented, result);
    }

    @Test
    void fallsBackToCodeLinesWhenBlankLineGroupsAreTooLarge() {
        String markdown = "# Code\n\n```text\n"
                + "first=" + "a".repeat(42) + "\n"
                + "second=" + "b".repeat(42) + "\n"
                + "third=" + "c".repeat(42) + "\n"
                + "```\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(90, 115, 20)).chunk(segmented);

        assertThat(result.oversizedBlocks()).isEmpty();
        assertThat(chunksWithFragments(result)).hasSizeGreaterThan(1).allSatisfy(chunk -> assertThat(
                chunk.blockFragments().getFirst().splitStrategy())
                .isEqualTo(RagBlockSplitStrategy.FENCED_CODE_LINES));
    }

    @Test
    void diagnosesCodeLineThatCannotBeSafelySplit() {
        String markdown = "# Code\n\n```text\nvalue=" + "x".repeat(180) + "\n```\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(60, 100, 20)).chunk(segmented);

        assertThat(result.oversizedBlocks()).hasSize(1);
        assertThat(result.splitFailures()).singleElement().satisfies(failure -> {
            assertThat(failure.reason()).isEqualTo(RagBlockSplitFailureReason.ATOMIC_PART_EXCEEDS_LIMIT);
            assertThat(failure.attemptedStrategy()).isEqualTo(RagBlockSplitStrategy.FENCED_CODE_LINES);
        });
    }

    @Test
    void diagnosesListItemThatCannotBeSafelySplit() {
        String markdown = "# Steps\n\n- one " + "x".repeat(180) + "\n";
        var segmented = segmenter.segment(List.of(document("doc", markdown)));

        RagChunkingResult result = chunker(new RagChunkingOptions(60, 100, 20)).chunk(segmented);

        assertThat(result.oversizedBlocks()).hasSize(1);
        assertThat(result.splitFailures()).singleElement().satisfies(failure -> {
            assertThat(failure.reason()).isEqualTo(RagBlockSplitFailureReason.ATOMIC_PART_EXCEEDS_LIMIT);
            assertThat(failure.attemptedStrategy()).isEqualTo(RagBlockSplitStrategy.LIST_TOP_LEVEL_ITEMS);
        });
    }

    @Test
    void producesStableIdsAndOrder() {
        var segmented = segmenter.segment(List.of(
                document("b", "# B\n\nBody B.\n"),
                document("a", "# A\n\nBody A.\n")
        ));
        RagTextChunker chunker = chunker(new RagChunkingOptions(60, 90, 20));

        RagChunkingResult first = chunker.chunk(segmented);
        RagChunkingResult second = chunker.chunk(segmented);

        assertThat(second).isEqualTo(first);
        assertThat(first.chunks()).extracting(RagTextChunk::documentId)
                .containsExactly("a", "b");
    }

    @Test
    void rejectsInvalidInputAndContextMismatch() {
        assertThatThrownBy(() -> chunker(RagChunkingOptions.defaults()).chunk(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("segmentationResult must not be null");

        RagTokenCounter smallContext = counterWithContext(100);
        RagTextChunker chunker = new RagTextChunker(smallContext, new RagChunkingOptions(60, 120, 20));
        assertThatThrownBy(() -> chunker.chunk(segmenter.segment(List.of(
                document("doc", "Body.\n")
        ))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxTokens must not exceed tokenizer context");
    }

    private void assertAllContentAccountedFor(com.example.dataplatform.rag.domain.internal.RagSegmentationResult segmented,
                                              RagChunkingResult result) {
        Set<String> expected = segmented.documents().stream()
                .flatMap(document -> document.sections().stream())
                .flatMap(section -> section.blocks().stream())
                .filter(block -> !block.rawMarkdown().isBlank())
                .map(RagMarkdownBlock::blockId)
                .collect(Collectors.toSet());
        Set<String> actual = result.chunks().stream()
                .flatMap(chunk -> chunk.blockIds().stream())
                .collect(Collectors.toSet());
        actual.addAll(result.oversizedBlocks().stream()
                .map(oversized -> oversized.blockId())
                .toList());
        assertThat(actual).containsAll(expected);
    }

    private RagTextChunker chunker(RagChunkingOptions options) {
        return new RagTextChunker(counterWithContext(8192), options);
    }

    private List<RagTextChunk> chunksWithFragments(RagChunkingResult result) {
        return result.chunks().stream().filter(chunk -> !chunk.blockFragments().isEmpty()).toList();
    }

    private void assertFragmentCoverage(String markdown, List<RagTextChunk> chunks) {
        String reconstructed = chunks.stream().map(RagTextChunk::rawMarkdown).reduce("", String::concat);
        int start = chunks.getFirst().startOffset();
        int end = chunks.getLast().endOffset();
        assertThat(reconstructed).isEqualTo(markdown.substring(start, end));
        for (int index = 1; index < chunks.size(); index++) {
            assertThat(chunks.get(index).startOffset()).isEqualTo(chunks.get(index - 1).endOffset());
        }
    }

    private int count(String value, String needle) {
        return (value.length() - value.replace(needle, "").length()) / needle.length();
    }

    private RagTokenCounter counterWithContext(int maxContextTokens) {
        return new RagTokenCounter() {
            @Override
            public RagTokenCount count(String text, RagEmbeddingInputType inputType) {
                return new RagTokenCount("test-tokenizer", inputType, text.length(), maxContextTokens);
            }

            @Override
            public void close() {
            }
        };
    }

    private RagCanonicalDocument document(String documentId, String markdown) {
        RagDocumentSource source = new RagDocumentSource(
                "workspace", "Workspace", "uuid-" + documentId, "Document " + documentId,
                documentId + ".md", false, null, 0, List.of(),
                tempDirectory.resolve(documentId), sha256(markdown)
        );
        return new RagCanonicalDocument(documentId, markdown, sha256(markdown), source, List.of(source));
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}

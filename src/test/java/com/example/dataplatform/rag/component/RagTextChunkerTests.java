package com.example.dataplatform.rag.component;

import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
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

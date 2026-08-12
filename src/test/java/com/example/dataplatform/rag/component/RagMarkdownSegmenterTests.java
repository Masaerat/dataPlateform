package com.example.dataplatform.rag.component;

import com.example.dataplatform.rag.domain.enums.RagMarkdownBlockType;
import com.example.dataplatform.rag.domain.internal.RagCanonicalDocument;
import com.example.dataplatform.rag.domain.internal.RagDocumentSource;
import com.example.dataplatform.rag.domain.internal.RagMarkdownBlock;
import com.example.dataplatform.rag.domain.internal.RagMarkdownSection;
import com.example.dataplatform.rag.domain.internal.RagSegmentationResult;
import com.example.dataplatform.rag.domain.internal.RagSegmentedDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagMarkdownSegmenterTests {
    @TempDir
    Path tempDirectory;

    private final RagMarkdownSegmenter segmenter = new RagMarkdownSegmenter();

    @Test
    void returnsEmptyResultForEmptyInput() {
        RagSegmentationResult result = segmenter.segment(List.of());

        assertThat(result.documents()).isEmpty();
        assertThat(result.inputDocuments()).isZero();
        assertThat(result.segmentedDocuments()).isZero();
        assertThat(result.sections()).isZero();
        assertThat(result.blocks()).isZero();
    }

    @Test
    void buildsHeadingPathsAndKeepsPreamble() {
        String markdown = "Introduction.\n\n"
                + "# Deployment\n\nOverview.\n\n"
                + "## Linux\n\nLinux details.\n\n"
                + "### Docker\n\nDocker details.\n\n"
                + "## Windows\n\nWindows details.\n";

        RagSegmentedDocument result = segmenter.segment(List.of(document("doc", markdown)))
                .documents().getFirst();

        assertThat(result.sections()).extracting(RagMarkdownSection::headingPath)
                .containsExactly(
                        List.of(),
                        List.of("Deployment"),
                        List.of("Deployment", "Linux"),
                        List.of("Deployment", "Linux", "Docker"),
                        List.of("Deployment", "Windows")
                );
        assertLossless(result);
    }

    @Test
    void recognizesSetextHeadings() {
        String markdown = "Title\n=====\n\nBody.\n\nSubtitle\n--------\n\nDetails.\n";

        RagSegmentedDocument result = segmenter.segment(List.of(document("doc", markdown)))
                .documents().getFirst();

        assertThat(result.sections()).extracting(RagMarkdownSection::headingPath)
                .containsExactly(List.of("Title"), List.of("Title", "Subtitle"));
        assertLossless(result);
    }

    @Test
    void replacesDeeperHeadingWhenHeadingLevelsStartIrregularly() {
        String markdown = "### Deep start\n\nDetails.\n\n## Shallower\n\nMore details.\n";

        RagSegmentedDocument result = segmenter.segment(List.of(document("doc", markdown)))
                .documents().getFirst();

        assertThat(result.sections()).extracting(RagMarkdownSection::headingPath)
                .containsExactly(List.of("Deep start"), List.of("Shallower"));
        assertLossless(result);
    }

    @Test
    void keepsFencedCodeAndTableAsWholeBlocks() {
        String markdown = "# Guide\n\n"
                + "```java\n# not a heading\nSystem.out.println(\"x\");\n```\n\n"
                + "| Name | Value |\n| --- | --- |\n| mode | safe |\n";

        RagSegmentedDocument result = segmenter.segment(List.of(document("doc", markdown)))
                .documents().getFirst();
        List<RagMarkdownBlock> contentBlocks = result.sections().getFirst().blocks().stream()
                .filter(block -> block.type() != RagMarkdownBlockType.BLANK_LINES)
                .toList();

        assertThat(result.sections()).hasSize(1);
        assertThat(result.sections().getFirst().headingPath()).containsExactly("Guide");
        assertThat(contentBlocks).extracting(RagMarkdownBlock::type)
                .containsExactly(
                        RagMarkdownBlockType.HEADING,
                        RagMarkdownBlockType.FENCED_CODE,
                        RagMarkdownBlockType.TABLE
                );
        assertThat(contentBlocks.get(1).rawMarkdown()).contains("# not a heading");
        assertThat(result.sections()).noneMatch(section -> section.headingPath().contains("not a heading"));
        assertLossless(result);
    }

    @Test
    void classifiesListsQuotesHtmlIndentedCodeAndThematicBreaks() {
        String markdown = "- first\n- second\n\n"
                + "> quoted\n\n"
                + "<div>html</div>\n\n"
                + "    indented code\n\n"
                + "---\n";

        RagSegmentedDocument result = segmenter.segment(List.of(document("doc", markdown)))
                .documents().getFirst();

        assertThat(result.sections()).hasSize(1);
        assertThat(result.sections().getFirst().blocks()).extracting(RagMarkdownBlock::type)
                .contains(
                        RagMarkdownBlockType.LIST,
                        RagMarkdownBlockType.BLOCK_QUOTE,
                        RagMarkdownBlockType.HTML,
                        RagMarkdownBlockType.INDENTED_CODE,
                        RagMarkdownBlockType.THEMATIC_BREAK
                );
        assertLossless(result);
    }

    @Test
    void keepsHeadinglessAndEmptyDocuments() {
        RagSegmentationResult result = segmenter.segment(List.of(
                document("body", "Plain paragraph.\n"),
                document("empty", "")
        ));

        RagSegmentedDocument body = result.documents().stream()
                .filter(document -> document.canonicalDocument().documentId().equals("body"))
                .findFirst().orElseThrow();
        RagSegmentedDocument empty = result.documents().stream()
                .filter(document -> document.canonicalDocument().documentId().equals("empty"))
                .findFirst().orElseThrow();
        assertThat(body.sections()).hasSize(1);
        assertThat(body.sections().getFirst().headingPath()).isEmpty();
        assertThat(empty.sections()).hasSize(1);
        assertThat(empty.sections().getFirst().rawMarkdown()).isEmpty();
        assertThat(empty.sections().getFirst().blocks()).isEmpty();
        assertLossless(body);
        assertLossless(empty);
    }

    @Test
    void producesStableOutputForDifferentInputOrders() {
        List<RagCanonicalDocument> documents = new ArrayList<>(List.of(
                document("b", "# B\n\nBody B.\n"),
                document("a", "# A\n\nBody A.\n")
        ));
        RagSegmentationResult first = segmenter.segment(documents);
        Collections.reverse(documents);

        RagSegmentationResult second = segmenter.segment(documents);

        assertThat(second).isEqualTo(first);
        assertThat(first.documents()).extracting(document -> document.canonicalDocument().documentId())
                .containsExactly("a", "b");
    }

    @Test
    void returnsImmutableCollections() {
        RagSegmentationResult result = segmenter.segment(List.of(
                document("doc", "# Title\n\nBody.\n")
        ));
        RagMarkdownSection section = result.documents().getFirst().sections().getFirst();

        assertThatThrownBy(() -> result.documents().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.documents().getFirst().sections().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> section.headingPath().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> section.blocks().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsNullInputAndNullElements() {
        assertThatThrownBy(() -> segmenter.segment(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("canonicalDocuments must not be null");
        assertThatThrownBy(() -> segmenter.segment(Collections.singletonList(null)))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("canonicalDocuments must not contain null elements");
    }

    private void assertLossless(RagSegmentedDocument document) {
        String markdown = document.canonicalDocument().normalizedMarkdown();
        assertThat(document.sections().stream()
                .map(RagMarkdownSection::rawMarkdown)
                .reduce("", String::concat)).isEqualTo(markdown);

        int expectedSectionOffset = 0;
        for (int sectionIndex = 0; sectionIndex < document.sections().size(); sectionIndex++) {
            RagMarkdownSection section = document.sections().get(sectionIndex);
            assertThat(section.sectionIndex()).isEqualTo(sectionIndex);
            assertThat(section.startOffset()).isEqualTo(expectedSectionOffset);
            assertThat(section.rawMarkdown())
                    .isEqualTo(markdown.substring(section.startOffset(), section.endOffset()));
            assertThat(section.blocks().stream()
                    .map(RagMarkdownBlock::rawMarkdown)
                    .reduce("", String::concat)).isEqualTo(section.rawMarkdown());

            int expectedBlockOffset = section.startOffset();
            for (int blockIndex = 0; blockIndex < section.blocks().size(); blockIndex++) {
                RagMarkdownBlock block = section.blocks().get(blockIndex);
                assertThat(block.blockIndex()).isEqualTo(blockIndex);
                assertThat(block.startOffset()).isEqualTo(expectedBlockOffset);
                assertThat(block.rawMarkdown())
                        .isEqualTo(markdown.substring(block.startOffset(), block.endOffset()));
                expectedBlockOffset = block.endOffset();
            }
            assertThat(expectedBlockOffset).isEqualTo(section.endOffset());
            expectedSectionOffset = section.endOffset();
        }
        assertThat(expectedSectionOffset).isEqualTo(markdown.length());
    }

    private RagCanonicalDocument document(String documentId, String markdown) {
        RagDocumentSource source = new RagDocumentSource(
                "workspace",
                "Workspace",
                "uuid-" + documentId,
                "Document " + documentId,
                documentId + ".md",
                false,
                null,
                0,
                List.of(),
                tempDirectory.resolve(documentId),
                sha256(markdown)
        );
        return new RagCanonicalDocument(
                documentId,
                markdown,
                sha256(markdown),
                source,
                List.of(source)
        );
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

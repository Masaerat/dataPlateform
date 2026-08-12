package com.example.dataplatform.rag.smoke;

import com.example.dataplatform.rag.component.RagDocumentCanonicalizer;
import com.example.dataplatform.rag.component.RagMarkdownSegmenter;
import com.example.dataplatform.rag.component.RagSnapshotReader;
import com.example.dataplatform.rag.domain.internal.RagMarkdownBlock;
import com.example.dataplatform.rag.domain.internal.RagMarkdownSection;
import com.example.dataplatform.rag.domain.internal.RagSegmentationResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class RagMarkdownSegmentationRealCorpusSmokeTests {
    @Test
    @EnabledIfSystemProperty(named = "rag.snapshot.root", matches = ".+")
    void segmentsConfiguredExportedSnapshotWithoutLosingMarkdown() {
        Path root = Path.of(System.getProperty("rag.snapshot.root")).toAbsolutePath().normalize();
        var scanResult = new RagSnapshotReader(new ObjectMapper()).scan(root);
        var canonicalResult = new RagDocumentCanonicalizer().canonicalize(scanResult.documents());
        RagSegmentationResult result = new RagMarkdownSegmenter()
                .segment(canonicalResult.documents());

        System.out.printf("RAG segmentation smoke: documents=%d, sections=%d, blocks=%d%n",
                result.segmentedDocuments(), result.sections(), result.blocks());

        assertThat(result.inputDocuments()).isEqualTo(378);
        assertThat(result.segmentedDocuments()).isEqualTo(378);
        assertThat(result.sections()).isGreaterThanOrEqualTo(378);
        assertThat(result.blocks()).isGreaterThan(0);
        assertThat(result.documents()).allSatisfy(document -> {
            String markdown = document.canonicalDocument().normalizedMarkdown();
            assertThat(document.sections().stream()
                    .map(RagMarkdownSection::rawMarkdown)
                    .reduce("", String::concat)).isEqualTo(markdown);
            assertThat(document.sections()).allSatisfy(section -> {
                assertThat(section.rawMarkdown())
                        .isEqualTo(markdown.substring(section.startOffset(), section.endOffset()));
                assertThat(section.blocks().stream()
                        .map(RagMarkdownBlock::rawMarkdown)
                        .reduce("", String::concat)).isEqualTo(section.rawMarkdown());
            });
        });
    }
}

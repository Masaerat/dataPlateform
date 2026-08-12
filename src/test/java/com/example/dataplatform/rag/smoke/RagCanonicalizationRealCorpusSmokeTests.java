package com.example.dataplatform.rag.smoke;

import com.example.dataplatform.rag.component.RagDocumentCanonicalizer;
import com.example.dataplatform.rag.component.RagSnapshotReader;
import com.example.dataplatform.rag.domain.internal.RagCanonicalizationResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class RagCanonicalizationRealCorpusSmokeTests {
    @Test
    @EnabledIfSystemProperty(named = "rag.snapshot.root", matches = ".+")
    void canonicalizesConfiguredExportedSnapshot() {
        Path root = Path.of(System.getProperty("rag.snapshot.root")).toAbsolutePath().normalize();
        var scanResult = new RagSnapshotReader(new ObjectMapper()).scan(root);
        RagCanonicalizationResult result = new RagDocumentCanonicalizer()
                .canonicalize(scanResult.documents());

        System.out.printf("RAG canonicalization smoke: input=%d, canonical=%d, duplicates=%d, sources=%d%n",
                result.inputOccurrences(), result.canonicalDocuments(), result.duplicateOccurrences(),
                result.documents().stream().mapToInt(document -> document.sources().size()).sum());

        assertThat(result.inputOccurrences()).isEqualTo(459);
        assertThat(result.canonicalDocuments()).isEqualTo(378);
        assertThat(result.duplicateOccurrences()).isEqualTo(81);
        assertThat(result.documents()).allSatisfy(document -> {
            assertThat(document.sources()).isNotEmpty();
            assertThat(document.sources()).contains(document.primarySource());
            assertThat(document.documentId()).isEqualTo(document.contentHash());
        });
        assertThat(result.documents().stream()
                .mapToInt(document -> document.sources().size())
                .sum()).isEqualTo(459);
    }
}

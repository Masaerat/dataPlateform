package com.example.dataplatform.rag.smoke;

import com.example.dataplatform.rag.component.RagSnapshotReader;
import com.example.dataplatform.rag.domain.internal.RagSnapshotScanResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class RagSnapshotRealCorpusSmokeTests {
    @Test
    @EnabledIfSystemProperty(named = "rag.snapshot.root", matches = ".+")
    void scansConfiguredExportedSnapshot() {
        Path root = Path.of(System.getProperty("rag.snapshot.root")).toAbsolutePath().normalize();
        RagSnapshotScanResult result = new RagSnapshotReader(new ObjectMapper()).scan(root);

        System.out.printf("RAG snapshot smoke: documents=%d, exclusions=%d, "
                        + "coverageFailures=%d, issues=%d%n",
                result.documents().size(), result.sourceExclusions().size(),
                result.coverageFailures().size(), result.issues().size());

        assertThat(result.documents()).isNotEmpty();
        assertThat(result.documents()).allSatisfy(document -> {
            assertThat(document.contentHash()).hasSize(64);
            assertThat(document.sourceDirectory()).startsWith(root);
        });
    }
}

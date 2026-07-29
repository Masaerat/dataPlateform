package com.example.dataplatform.component.file;

import com.example.dataplatform.dingtalk.domain.internal.MarkdownConversionResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LocalExportWriterTests {
    @TempDir
    Path tempDir;

    @Test
    void writesReadmeAndManifestUnderSanitizedPath() throws Exception {
        LocalExportWriter writer = new LocalExportWriter();
        Path documentDirectory = writer.resolveDocumentDirectory(tempDir, List.of("Version Docs", "Review:Report"));
        MarkdownConversionResult result = new MarkdownConversionResult("# Review Report\n", 0, List.of());

        writer.writeDocument(documentDirectory, "Review:Report", "doc-1", result);

        assertThat(Files.exists(documentDirectory.resolve("README.md"))).isTrue();
        assertThat(Files.readString(documentDirectory.resolve("README.md"))).contains("# Review Report");
        assertThat(Files.exists(documentDirectory.resolve("manifest.json"))).isTrue();
        assertThat(documentDirectory.toString()).contains("Review_Report");
    }
}

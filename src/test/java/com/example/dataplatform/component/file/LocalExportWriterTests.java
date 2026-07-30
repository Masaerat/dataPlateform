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

    @Test
    void prepareDocumentDirectoryRemovesOnlyGeneratedExportFiles() throws Exception {
        LocalExportWriter writer = new LocalExportWriter();
        Path documentDirectory = tempDir.resolve("Document A");
        Files.createDirectories(documentDirectory.resolve("assets"));
        Files.createDirectories(documentDirectory.resolve("attachments"));
        Files.createDirectories(documentDirectory.resolve("references"));
        Files.writeString(documentDirectory.resolve("README.md"), "old");
        Files.writeString(documentDirectory.resolve("manifest.json"), "{}");
        Files.writeString(documentDirectory.resolve("assets").resolve("old.png"), "old-image");
        Files.writeString(documentDirectory.resolve("attachments").resolve("old.rar"), "old-attachment");
        Files.writeString(documentDirectory.resolve("references").resolve("old.md"), "old-reference");
        Files.writeString(documentDirectory.resolve("manual-note.txt"), "keep");

        writer.prepareDocumentDirectory(documentDirectory);

        assertThat(Files.exists(documentDirectory.resolve("README.md"))).isFalse();
        assertThat(Files.exists(documentDirectory.resolve("manifest.json"))).isFalse();
        assertThat(Files.exists(documentDirectory.resolve("assets"))).isFalse();
        assertThat(Files.exists(documentDirectory.resolve("attachments"))).isFalse();
        assertThat(Files.exists(documentDirectory.resolve("references"))).isFalse();
        assertThat(Files.readString(documentDirectory.resolve("manual-note.txt"))).isEqualTo("keep");
    }
}

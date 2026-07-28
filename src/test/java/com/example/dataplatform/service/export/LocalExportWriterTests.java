package com.example.dataplatform.service.export;

import com.example.dataplatform.service.export.impl.DefaultLocalExportWriter;
import com.example.dataplatform.service.export.model.MarkdownConversionResult;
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
        LocalExportWriter writer = new DefaultLocalExportWriter();
        Path documentDirectory = writer.resolveDocumentDirectory(tempDir, List.of("版本资料", "验收:报告"));
        MarkdownConversionResult result = new MarkdownConversionResult("# 验收报告\n", 0, List.of());

        writer.writeDocument(documentDirectory, "验收:报告", "doc-1", result);

        assertThat(Files.exists(documentDirectory.resolve("README.md"))).isTrue();
        assertThat(Files.readString(documentDirectory.resolve("README.md"))).contains("# 验收报告");
        assertThat(Files.exists(documentDirectory.resolve("manifest.json"))).isTrue();
        assertThat(documentDirectory.toString()).contains("验收_报告");
    }
}

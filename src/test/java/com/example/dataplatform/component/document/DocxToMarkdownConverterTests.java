package com.example.dataplatform.component.document;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class DocxToMarkdownConverterTests {
    @TempDir
    Path tempDir;

    @Test
    void convertsDocxBodyTextAndImagePlaceholderToMarkdown() throws Exception {
        Path docx = tempDir.resolve("source.docx");
        createDocx(docx, """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p><w:r><w:t>First paragraph</w:t></w:r></w:p>
                    <w:p><w:r><w:t>Second paragraph</w:t></w:r></w:p>
                    <w:p><w:r><w:drawing /></w:r></w:p>
                  </w:body>
                </w:document>
                """);
        Path output = tempDir.resolve("output");

        var result = new DocxToMarkdownConverter().convert(docx, output, "Document A", "doc-1");

        assertThat(result.markdown()).contains("# Document A");
        assertThat(result.markdown()).contains("First paragraph");
        assertThat(result.markdown()).contains("Second paragraph");
        assertThat(result.markdown()).contains("![image-01](assets/image-01.png)");
        assertThat(result.imagesExtracted()).isEqualTo(1);
        assertThat(Files.exists(output.resolve("assets/image-01.png"))).isTrue();
    }

    private void createDocx(Path docx, String documentXml) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(docx))) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(documentXml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();

            zip.putNextEntry(new ZipEntry("word/media/image1.png"));
            zip.write(new byte[]{1, 2, 3});
            zip.closeEntry();
        }
    }
}

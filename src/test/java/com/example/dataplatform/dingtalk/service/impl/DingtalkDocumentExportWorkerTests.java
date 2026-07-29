package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.client.DingtalkClient;
import com.example.dataplatform.dingtalk.client.response.DingtalkExportSubmitResult;
import com.example.dataplatform.dingtalk.client.response.DingtalkExportTaskResult;
import com.example.dataplatform.dingtalk.client.response.DingtalkNode;
import com.example.dataplatform.dingtalk.client.response.DingtalkNodePage;
import com.example.dataplatform.dingtalk.client.response.DingtalkWorkspace;
import com.example.dataplatform.dingtalk.service.impl.DingtalkDocumentExportWorker;
import com.example.dataplatform.component.document.DocxImageExtractor;
import com.example.dataplatform.component.file.LocalExportWriter;
import com.example.dataplatform.component.document.MarkdownImageLocalizer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class DingtalkDocumentExportWorkerTests {
    @TempDir
    Path tempDir;

    @Test
    void combinesDirectMarkdownBodyWithDocxImages() throws Exception {
        DingtalkExportDocument document = newDocument();
        MarkdownAndDocxClient client = new MarkdownAndDocxClient();

        DingtalkDocumentExportWorker worker = new DingtalkDocumentExportWorker(
                client,
                new LocalExportWriter(),
                new DocxImageExtractor(),
                new MarkdownImageLocalizer(),
                Duration.ofMillis(1),
                Duration.ofMillis(50)
        );

        DingtalkExportDocument result = worker.exportDocument("operator-1", document, tempDir);

        Path documentDirectory = Path.of(result.getLocalPath());
        String readme = Files.readString(documentDirectory.resolve("README.md"));
        assertThat(result.getStatus()).isEqualTo(DingtalkExportDocumentStatus.SUCCESS);
        assertThat(readme).contains("# Direct Markdown");
        assertThat(readme).contains("| header | value |");
        assertThat(readme).contains("![picture.png](assets/image-01.png)");
        assertThat(readme).doesNotContain("/core/api/resources/img");
        assertThat(Files.readAllBytes(documentDirectory.resolve("assets/image-01.png")))
                .containsExactly(1, 2, 3);
        assertThat(client.formats).containsExactly("markdown", "docx");
        assertThat(client.downloadedUrls).containsExactly("https://example.test/document.md", "https://example.test/document.docx");
    }

    @Test
    void failsDocumentWhenDirectMarkdownExportIsUnsupported() {
        DingtalkExportDocument document = newDocument();
        UnsupportedMarkdownClient client = new UnsupportedMarkdownClient();

        DingtalkDocumentExportWorker worker = new DingtalkDocumentExportWorker(
                client,
                new LocalExportWriter(),
                new DocxImageExtractor(),
                new MarkdownImageLocalizer(),
                Duration.ofMillis(1),
                Duration.ofMillis(50)
        );

        DingtalkExportDocument result = worker.exportDocument("operator-1", document, tempDir);

        assertThat(result.getStatus()).isEqualTo(DingtalkExportDocumentStatus.FAILED);
        assertThat(result.getErrorMessage()).contains("targetFormat unsupported");
        assertThat(client.formats).containsExactly("markdown");
    }

    private DingtalkExportDocument newDocument() {
        DingtalkExportDocument document = new DingtalkExportDocument();
        document.setId(1L);
        document.setJobId("exp_001");
        document.setDentryUuid("doc-1");
        document.setDocName("Document A");
        document.setSourcePathJson("[\"version\",\"Document A\"]");
        document.setStatus(DingtalkExportDocumentStatus.PENDING);
        return document;
    }

    private static class FakeDingtalkClient implements DingtalkClient {
        @Override
        public DingtalkNodePage<DingtalkWorkspace> listWorkspaces(String operatorId, String nextToken) {
            return new DingtalkNodePage<>(List.of(), null);
        }

        @Override
        public DingtalkNodePage<DingtalkNode> listNodes(String operatorId, String parentNodeId, String nextToken) {
            return new DingtalkNodePage<>(List.of(), null);
        }

        @Override
        public DingtalkExportTaskResult queryExportTask(String operatorId, String taskId) {
            return new DingtalkExportTaskResult("success", "https://example.test/" + taskId, null);
        }
    }

    private static class MarkdownAndDocxClient extends FakeDingtalkClient {
        private final List<String> formats = new ArrayList<>();
        private final List<String> downloadedUrls = new ArrayList<>();

        @Override
        public DingtalkExportSubmitResult submitExport(String operatorId, String dentryUuid, String targetFormat) {
            formats.add(targetFormat);
            return switch (targetFormat) {
                case "markdown" -> new DingtalkExportSubmitResult("task-markdown", "https://example.test/document.md");
                case "docx" -> new DingtalkExportSubmitResult("task-docx", "https://example.test/document.docx");
                default -> throw new RuntimeException("targetFormat unsupported: " + targetFormat);
            };
        }

        @Override
        public void downloadFile(String downloadUrl, Path targetFile) {
            try {
                downloadedUrls.add(downloadUrl);
                if (downloadUrl.endsWith(".docx")) {
                    writeDocxWithImage(targetFile);
                    return;
                }
                Files.writeString(targetFile, "# Direct Markdown\n\n| header | value |\n|---|---|\n| a | b |\n\n![picture.png](/core/api/resources/img/img-1 \"\")\n");
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }

        private void writeDocxWithImage(Path targetFile) throws Exception {
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(targetFile))) {
                zip.putNextEntry(new ZipEntry("word/document.xml"));
                zip.write("""
                        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                        <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                          <w:body><w:p><w:r><w:t>Ignored DOCX body</w:t></w:r></w:p></w:body>
                        </w:document>
                        """.getBytes());
                zip.closeEntry();

                zip.putNextEntry(new ZipEntry("word/media/image1.png"));
                zip.write(new byte[]{1, 2, 3});
                zip.closeEntry();
            }
        }
    }

    private static class UnsupportedMarkdownClient extends FakeDingtalkClient {
        private final List<String> formats = new ArrayList<>();

        @Override
        public DingtalkExportSubmitResult submitExport(String operatorId, String dentryUuid, String targetFormat) {
            formats.add(targetFormat);
            throw new RuntimeException("targetFormat unsupported: " + targetFormat);
        }
    }
}

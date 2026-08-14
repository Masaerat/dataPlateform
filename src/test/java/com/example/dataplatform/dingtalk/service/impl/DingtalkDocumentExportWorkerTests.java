package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
    void writesRefreshToJobStagingWithoutChangingPublishedCache() throws Exception {
        Path existingDirectory = tempDir.resolve("previous-export").resolve("Document A");
        Files.createDirectories(existingDirectory.resolve("assets"));
        Files.writeString(existingDirectory.resolve("README.md"), "# Old Markdown\n");
        Files.writeString(existingDirectory.resolve("assets").resolve("old-image.png"), "old");
        Files.writeString(existingDirectory.resolve("manual-note.txt"), "keep");

        DingtalkExportDocument document = newDocument();
        document.setLocalPath(existingDirectory.toString());
        MarkdownAndDocxClient client = new MarkdownAndDocxClient();

        DingtalkDocumentExportWorker worker = new DingtalkDocumentExportWorker(
                client,
                new LocalExportWriter(),
                new DocxImageExtractor(),
                new MarkdownImageLocalizer(),
                Duration.ofMillis(1),
                Duration.ofMillis(50)
        );

        DingtalkExportDocument result = worker.exportDocument("operator-1", document, tempDir.resolve("new-job"));

        Path documentDirectory = Path.of(result.getLocalPath());
        assertThat(documentDirectory).isEqualTo(
                tempDir.resolve("new-job/.staging/exp_001/doc-1"));
        assertThat(Files.readString(documentDirectory.resolve("README.md"))).contains("# Direct Markdown");
        assertThat(Files.readAllBytes(documentDirectory.resolve("assets").resolve("image-01.png")))
                .containsExactly(1, 2, 3);
        assertThat(Files.readString(existingDirectory.resolve("README.md"))).isEqualTo("# Old Markdown\n");
        assertThat(Files.readString(existingDirectory.resolve("manual-note.txt"))).isEqualTo("keep");
    }

    @Test
    void keepsPublishedCacheWhenRefreshFails() throws Exception {
        Path oldCache = tempDir.resolve("cache/workspace/doc-1/old-version");
        Files.createDirectories(oldCache);
        Files.writeString(oldCache.resolve("README.md"), "旧版本");

        DingtalkExportDocument document = newDocument();
        document.setLocalPath(oldCache.toString());
        DingtalkDocumentExportWorker worker = new DingtalkDocumentExportWorker(
                new UnsupportedMarkdownClient(),
                new LocalExportWriter(),
                new DocxImageExtractor(),
                new MarkdownImageLocalizer(),
                Duration.ofMillis(1),
                Duration.ofMillis(50)
        );

        DingtalkExportDocument result = worker.exportDocument("operator-1", document, tempDir);

        assertThat(oldCache.resolve("README.md")).hasContent("旧版本");
        assertThat(result.getStatus()).isEqualTo(DingtalkExportDocumentStatus.FAILED);
        assertThat(tempDir.resolve(".staging/exp_001/doc-1")).doesNotExist();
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

    @Test
    void exportsTopLevelSpreadsheetDocumentInsideDocumentDirectoryWithoutTryingMarkdown() throws Exception {
        DingtalkExportDocument document = newDocument();
        document.setDocName("account-sheet.xlsx");
        document.setDentryUuid("sheet-node");
        TopLevelAttachmentClient client = new TopLevelAttachmentClient();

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
        assertThat(readme).contains("# account-sheet.xlsx");
        assertThat(readme).contains("[account-sheet.xlsx](account-sheet.xlsx)");
        assertThat(Files.readAllBytes(documentDirectory.resolve("account-sheet.xlsx")))
                .containsExactly(21, 22, 23);
        assertThat(documentDirectory.resolve("attachments")).doesNotExist();
        assertThat(client.formats).isEmpty();
        assertThat(client.downloadedDentryUuids).containsExactly("sheet-node");
        assertThat(result.getDingtalkTaskId()).isNull();
    }

    @Test
    void exportsTopLevelAiSpreadsheetDocumentAsXlsxWithoutTryingMarkdown() throws Exception {
        DingtalkExportDocument document = newDocument();
        document.setDocName("skills.axls");
        document.setDentryUuid("sheet-node");
        TopLevelAttachmentClient client = new TopLevelAttachmentClient();

        DingtalkDocumentExportWorker worker = new DingtalkDocumentExportWorker(
                client,
                new LocalExportWriter(),
                new DocxImageExtractor(),
                new MarkdownImageLocalizer(),
                Duration.ofMillis(1),
                Duration.ofMillis(50)
        );

        DingtalkExportDocument result = worker.exportDocument("operator-1", document, tempDir);

        assertThat(result.getStatus()).isEqualTo(DingtalkExportDocumentStatus.SUCCESS);
        Path documentDirectory = Path.of(result.getLocalPath());
        String readme = Files.readString(documentDirectory.resolve("README.md"));
        assertThat(readme).contains("[skills.xlsx](skills.xlsx)");
        assertThat(Files.readAllBytes(documentDirectory.resolve("skills.xlsx")))
                .containsExactly(21, 22, 23);
        assertThat(documentDirectory.resolve("skills.axls")).doesNotExist();
        assertThat(documentDirectory.resolve("assets")).doesNotExist();
        assertThat(documentDirectory.resolve("attachments")).doesNotExist();
        assertThat(client.formats).containsExactly("xlsx");
        assertThat(client.downloadedDentryUuids).isEmpty();
    }

    @Test
    void excludesUnsupportedTopLevelExtensionWithoutSubmittingExport() {
        DingtalkExportDocument document = newDocument();
        document.setDocName("rules.able");
        UnsupportedExtensionClient client = new UnsupportedExtensionClient();

        DingtalkDocumentExportWorker worker = new DingtalkDocumentExportWorker(
                client,
                new LocalExportWriter(),
                new DocxImageExtractor(),
                new MarkdownImageLocalizer(),
                Duration.ofMillis(1),
                Duration.ofMillis(50),
                2,
                Duration.ZERO,
                Duration.ZERO
        );

        DingtalkExportDocument result = worker.exportDocument("operator-1", document, tempDir);

        assertThat(result.getStatus()).isEqualTo(DingtalkExportDocumentStatus.EXCLUDED);
        assertThat(result.getErrorCode()).isNull();
        assertThat(result.getErrorMessage()).isNull();
        assertThat(result.getLocalPath()).isNull();
        assertThat(result.getFinishedAt()).isNotNull();
        assertThat(result.getRetryCount()).isZero();
        assertThat(result.getMaxRetryCount()).isEqualTo(2);
        assertThat(client.formats).isEmpty();
    }

    @Test
    void retriesRetryableDownloadFailureAndRecordsRetryCount() throws Exception {
        DingtalkExportDocument document = newDocument();
        document.setDocName("account-sheet.xlsx");
        document.setDentryUuid("sheet-node");
        FlakyDownloadClient client = new FlakyDownloadClient();

        DingtalkDocumentExportWorker worker = new DingtalkDocumentExportWorker(
                client,
                new LocalExportWriter(),
                new DocxImageExtractor(),
                new MarkdownImageLocalizer(),
                Duration.ofMillis(1),
                Duration.ofMillis(50),
                2,
                Duration.ZERO,
                Duration.ZERO
        );

        DingtalkExportDocument result = worker.exportDocument("operator-1", document, tempDir);

        Path documentDirectory = Path.of(result.getLocalPath());
        assertThat(result.getStatus()).isEqualTo(DingtalkExportDocumentStatus.SUCCESS);
        assertThat(result.getRetryCount()).isEqualTo(1);
        assertThat(result.getMaxRetryCount()).isEqualTo(2);
        assertThat(Files.readAllBytes(documentDirectory.resolve("account-sheet.xlsx")))
                .containsExactly(31, 32, 33);
        assertThat(client.downloadAttempts).isEqualTo(2);
        assertThat(client.formats).isEmpty();
        assertThat(client.downloadedDentryUuids).containsExactly("sheet-node", "sheet-node");
    }

    @Test
    void downloadsReferencedDocumentsAndRewritesLinksToLocalReadmes() throws Exception {
        DingtalkExportDocument document = newDocument();
        ReferencedDocumentClient client = new ReferencedDocumentClient();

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
        Path referencedDirectory = documentDirectory.resolve("references").resolve("原型设计方案");
        String referencedReadme = Files.readString(referencedDirectory.resolve("README.md"));

        assertThat(result.getStatus()).isEqualTo(DingtalkExportDocumentStatus.SUCCESS);
        assertThat(readme).contains("[原型设计方案](references/原型设计方案/README.md)");
        assertThat(readme).doesNotContain("dentryUuid=doc-2");
        assertThat(referencedReadme).contains("# Referenced Markdown");
        assertThat(referencedReadme).contains("![ref.png](assets/image-01.png)");
        assertThat(Files.readAllBytes(referencedDirectory.resolve("assets/image-01.png")))
                .containsExactly(4, 5, 6);
        assertThat(client.exportedDentryUuids).containsExactly("doc-1", "doc-1", "doc-2", "doc-2");
    }

    @Test
    void downloadsNonMarkdownLinksAsAttachmentsAndRewritesLinks() throws Exception {
        DingtalkExportDocument document = newDocument();
        AttachmentLinkClient client = new AttachmentLinkClient();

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
        assertThat(readme).contains("[release-package](attachments/release-package.rar)");
        assertThat(readme).contains("[binary-node.rar](attachments/binary-node.rar)");
        assertThat(readme).contains("[account-sheet](attachments/account-sheet.xlsx)");
        assertThat(Files.readAllBytes(documentDirectory.resolve("attachments").resolve("release-package.rar")))
                .containsExactly(7, 8, 9);
        assertThat(Files.readAllBytes(documentDirectory.resolve("attachments").resolve("binary-node.rar")))
                .containsExactly(10, 11, 12);
        assertThat(Files.readAllBytes(documentDirectory.resolve("attachments").resolve("account-sheet.xlsx")))
                .containsExactly(13, 14, 15);
        assertThat(client.downloadedUrls).contains("https://example.test/files/release-package.rar");
        assertThat(client.downloadedDentryUuids).containsExactly("binary-node");
    }

    @Test
    void keepsOrdinaryWebUrlWithoutDownloadingItAsAttachment() throws Exception {
        DingtalkExportDocument document = newDocument();
        OrdinaryWebLinkClient client = new OrdinaryWebLinkClient();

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
        String webUrl = "http://43.162.99.91:18789/";
        assertThat(result.getStatus()).isEqualTo(DingtalkExportDocumentStatus.SUCCESS);
        assertThat(Files.readString(documentDirectory.resolve("README.md"))).contains(webUrl);
        assertThat(client.downloadedUrls).doesNotContain(webUrl);
        assertThat(documentDirectory.resolve("attachments")).doesNotExist();
    }

    @Test
    void stopsBeforeDownloadAndWriteWhenCancellationArrivesAfterSubmit() throws Exception {
        DingtalkExportDocument document = newDocument();
        DingtalkClient client = mock(DingtalkClient.class);
        LocalExportWriter writer = mock(LocalExportWriter.class);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        CountDownLatch submitted = new CountDownLatch(1);
        CountDownLatch releaseSubmit = new CountDownLatch(1);
        Path staging = tempDir.resolve(".staging/exp_001/doc-1");
        when(writer.prepareStagingDirectory(tempDir, "exp_001", "doc-1")).thenReturn(staging);
        when(client.submitExport("operator-1", "doc-1", "markdown")).thenAnswer(invocation -> {
            submitted.countDown();
            releaseSubmit.await();
            return new DingtalkExportSubmitResult("task-1", "https://example.test/document.md");
        });
        DingtalkDocumentExportWorker worker = new DingtalkDocumentExportWorker(
                client, writer, new DocxImageExtractor(), new MarkdownImageLocalizer(),
                Duration.ofMillis(1), Duration.ofMillis(50));

        CompletableFuture<DingtalkExportDocument> result = CompletableFuture.supplyAsync(() ->
                worker.exportDocument("operator-1", document, tempDir, cancelled));
        assertThat(submitted.await(1, TimeUnit.SECONDS)).isTrue();
        cancelled.set(true);
        releaseSubmit.countDown();

        assertThat(result.get(2, TimeUnit.SECONDS).getStatus())
                .isEqualTo(DingtalkExportDocumentStatus.FAILED);
        verify(client, never()).downloadFile(any(), any());
        verify(writer, never()).writeDocument(any(), any(), any(), any());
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
        protected final List<String> downloadedUrls = new ArrayList<>();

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

    private static class TopLevelAttachmentClient extends FakeDingtalkClient {
        private final List<String> formats = new ArrayList<>();
        private final List<String> downloadedDentryUuids = new ArrayList<>();

        @Override
        public DingtalkExportSubmitResult submitExport(String operatorId, String dentryUuid, String targetFormat) {
            formats.add(targetFormat);
            if ("markdown".equals(targetFormat)) {
                throw new RuntimeException("spreadsheet should not be exported as markdown");
            }
            if ("xlsx".equals(targetFormat)) {
                return new DingtalkExportSubmitResult("task-sheet-xlsx", "https://example.test/sheet-node.xlsx");
            }
            throw new RuntimeException("targetFormat unsupported: " + targetFormat);
        }

        @Override
        public void downloadFile(String downloadUrl, Path targetFile) {
            try {
                Files.write(targetFile, new byte[]{21, 22, 23});
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }

        @Override
        public void downloadDentryFile(String operatorId, String dentryUuid, Path targetFile) {
            downloadedDentryUuids.add(dentryUuid);
            try {
                Files.write(targetFile, new byte[]{21, 22, 23});
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }
    }

    private static class UnsupportedExtensionClient extends FakeDingtalkClient {
        private final List<String> formats = new ArrayList<>();

        @Override
        public DingtalkExportSubmitResult submitExport(String operatorId, String dentryUuid, String targetFormat) {
            formats.add(targetFormat);
            throw new RuntimeException("should not submit export");
        }
    }

    private static class FlakyDownloadClient extends FakeDingtalkClient {
        private final List<String> formats = new ArrayList<>();
        private final List<String> downloadedDentryUuids = new ArrayList<>();
        private int downloadAttempts;

        @Override
        public DingtalkExportSubmitResult submitExport(String operatorId, String dentryUuid, String targetFormat) {
            formats.add(targetFormat);
            return new DingtalkExportSubmitResult("task-sheet-xlsx-" + formats.size(), "https://example.test/sheet-node.xlsx");
        }

        @Override
        public void downloadFile(String downloadUrl, Path targetFile) {
            downloadAttempts++;
            if (downloadAttempts == 1) {
                throw new BusinessException(ErrorCode.DINGTALK_DOWNLOAD_FAILED, "temporary read timeout");
            }
            try {
                Files.write(targetFile, new byte[]{31, 32, 33});
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }

        @Override
        public void downloadDentryFile(String operatorId, String dentryUuid, Path targetFile) {
            downloadedDentryUuids.add(dentryUuid);
            downloadAttempts++;
            if (downloadAttempts == 1) {
                throw new BusinessException(ErrorCode.DINGTALK_DOWNLOAD_FAILED, "temporary read timeout");
            }
            try {
                Files.write(targetFile, new byte[]{31, 32, 33});
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }
    }

    private static class ReferencedDocumentClient extends FakeDingtalkClient {
        private final List<String> exportedDentryUuids = new ArrayList<>();

        @Override
        public DingtalkExportSubmitResult submitExport(String operatorId, String dentryUuid, String targetFormat) {
            exportedDentryUuids.add(dentryUuid);
            return new DingtalkExportSubmitResult(
                    "task-" + dentryUuid + "-" + targetFormat,
                    "https://example.test/" + dentryUuid + "." + targetFormat
            );
        }

        @Override
        public void downloadFile(String downloadUrl, Path targetFile) {
            try {
                if (downloadUrl.endsWith("doc-1.markdown")) {
                    Files.writeString(targetFile, "# Main Markdown\n\n[原型设计方案](https://alidocs.dingtalk.com/i/nodes/doc-2?utm_scene=team_space)\n");
                    return;
                }
                if (downloadUrl.endsWith("doc-2.markdown")) {
                    Files.writeString(targetFile, "# Referenced Markdown\n\n![ref.png](/core/api/resources/img/ref \"\")\n");
                    return;
                }
                writeDocxWithImage(targetFile, downloadUrl.contains("doc-2") ? new byte[]{4, 5, 6} : new byte[]{1, 2, 3});
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }

        private void writeDocxWithImage(Path targetFile, byte[] imageBytes) throws Exception {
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
                zip.write(imageBytes);
                zip.closeEntry();
            }
        }
    }

    private static class AttachmentLinkClient extends FakeDingtalkClient {
        private final List<String> downloadedUrls = new ArrayList<>();
        private final List<String> downloadedDentryUuids = new ArrayList<>();

        @Override
        public DingtalkExportSubmitResult submitExport(String operatorId, String dentryUuid, String targetFormat) {
            if ("binary-node".equals(dentryUuid)) {
                throw new RuntimeException("targetFormat unsupported: " + targetFormat);
            }
            if ("sheet-node".equals(dentryUuid) && "markdown".equals(targetFormat)) {
                throw new RuntimeException("document type 'axls' can only be exported as xlsx");
            }
            if ("sheet-node".equals(dentryUuid) && "xlsx".equals(targetFormat)) {
                return new DingtalkExportSubmitResult("task-sheet-xlsx", "https://example.test/sheet-node.xlsx");
            }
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
                if (downloadUrl.endsWith("document.md")) {
                    Files.writeString(targetFile, """
                            # Main Markdown

                            [release-package](https://example.test/files/release-package.rar)

                            [binary-node.rar](https://alidocs.dingtalk.com/i/nodes/binary-node?utm_scene=team_space)

                            [account-sheet](https://alidocs.dingtalk.com/i/nodes/sheet-node?utm_scene=team_space)
                            """);
                    return;
                }
                if (downloadUrl.endsWith("release-package.rar")) {
                    Files.write(targetFile, new byte[]{7, 8, 9});
                    return;
                }
                if (downloadUrl.contains("binary-node")) {
                    Files.write(targetFile, new byte[]{10, 11, 12});
                    return;
                }
                if (downloadUrl.endsWith("sheet-node.xlsx")) {
                    Files.write(targetFile, new byte[]{13, 14, 15});
                    return;
                }
                writeDocxWithImage(targetFile);
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }

        @Override
        public void downloadDentryFile(String operatorId, String dentryUuid, Path targetFile) {
            downloadedDentryUuids.add(dentryUuid);
            try {
                Files.write(targetFile, new byte[]{10, 11, 12});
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
            }
        }
    }

    private static class OrdinaryWebLinkClient extends MarkdownAndDocxClient {
        @Override
        public void downloadFile(String downloadUrl, Path targetFile) {
            if (downloadUrl.endsWith("document.md")) {
                try {
                    downloadedUrls.add(downloadUrl);
                    Files.writeString(targetFile, """
                            # Main Markdown

                            [<span style="color: rgb(68, 68, 68);">http://43.162.99.91:18789/</span>](http://43.162.99.91:18789/)

                            [portal.com](https://allowed.example/)

                            [release](https://allowed.example/release/1.0)

                            [server page](https://allowed.example/index.jsp)
                            """);
                    return;
                } catch (Exception exception) {
                    throw new RuntimeException(exception);
                }
            }
            super.downloadFile(downloadUrl, targetFile);
        }
    }
}

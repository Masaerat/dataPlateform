package com.example.dataplatform.documentdelivery.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DocumentDeliveryProperties;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.documentdelivery.domain.internal.DocumentPackageResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ZipDocumentPackageServiceTests {
    @TempDir
    Path tempDir;

    private final ZipDocumentPackageService service = new ZipDocumentPackageService();

    @Test
    void packagesSuccessfulDocumentsAndFailureReport() throws IOException {
        Path docA = Files.createDirectories(tempDir.resolve("目录A/文档A"));
        Files.writeString(docA.resolve("README.md"), "# 文档A");
        Path docB = Files.createDirectories(tempDir.resolve("目录A/文档B"));
        Files.writeString(docB.resolve("README.md"), "# 文档B");

        DingtalkExportDocument successA = document("uuid-doc-a", "文档A", "[\"目录A\",\"文档A\"]", docA.toString(), null, null);
        DingtalkExportDocument successB = document("uuid-doc-b", "文档B", "[\"目录A\",\"文档B\"]", docB.toString(), null, null);
        DingtalkExportDocument failed = document("uuid-doc-c", "文档C", "[\"目录A\",\"文档C\"]", null,
                "DINGTALK_EXPORT_TIMEOUT", "导出超时。");

        DocumentPackageResult result = service.packageExport(
                "del_zip_001",
                tempDir.toString(),
                List.of(successA, successB),
                List.of(failed)
        );

        assertThat(result.packagedDocs()).isEqualTo(2);
        assertThat(result.failedDocs()).isEqualTo(1);
        assertThat(result.packagePath()).exists();

        try (ZipFile zipFile = new ZipFile(result.packagePath().toFile())) {
            assertThat(zipFile.getEntry("目录A/文档A/README.md")).isNotNull();
            assertThat(zipFile.getEntry("目录A/文档B/README.md")).isNotNull();
            assertThat(zipFile.getEntry("_failed-documents.json")).isNotNull();
        }
    }

    @Test
    void rejectsWhenNoPackageableLocalPathExists() {
        DingtalkExportDocument missing = document("uuid-doc-a", "文档A", "[\"目录A\",\"文档A\"]",
                tempDir.resolve("missing").toString(), null, null);

        assertThatThrownBy(() -> service.packageExport("del_zip_missing", tempDir.toString(), List.of(missing), List.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("No packageable documents");
    }

    @Test
    void packagesDocumentsOutsideOutputRootUsingSourcePath() throws IOException {
        Path outputRoot = Files.createDirectories(tempDir.resolve("delivery-output"));
        Path historicalRoot = Files.createDirectories(tempDir.resolve("historical-output"));
        Path docA = Files.createDirectories(historicalRoot.resolve("old-a"));
        Files.writeString(docA.resolve("manifest.json"), "{\"name\":\"文档A\"}");
        Path docB = Files.createDirectories(historicalRoot.resolve("old-b"));
        Files.writeString(docB.resolve("manifest.json"), "{\"name\":\"文档B\"}");

        DingtalkExportDocument successA = document("uuid-doc-a", "文档A", "[\"版本资料\",\"V1.6\",\"文档A\"]",
                docA.toString(), null, null);
        DingtalkExportDocument successB = document("uuid-doc-b", "文档B", "[\"版本资料\",\"V1.6\",\"文档B\"]",
                docB.toString(), null, null);

        DocumentPackageResult result = service.packageExport(
                "del_zip_historical",
                outputRoot.toString(),
                List.of(successA, successB),
                List.of()
        );

        assertThat(result.packagedDocs()).isEqualTo(2);
        try (ZipFile zipFile = new ZipFile(result.packagePath().toFile())) {
            assertThat(zipFile.getEntry("版本资料/V1.6/文档A/manifest.json")).isNotNull();
            assertThat(zipFile.getEntry("版本资料/V1.6/文档B/manifest.json")).isNotNull();
            assertThat(zipFile.getEntry("manifest.json")).isNull();
        }
    }

    @Test
    void keepsDocumentsWhoseSanitizedEntryNamesCollide() throws IOException {
        Path outputRoot = Files.createDirectories(tempDir.resolve("delivery-output"));
        Path historicalRoot = Files.createDirectories(tempDir.resolve("historical-output"));
        Path docA = Files.createDirectories(historicalRoot.resolve("old-a"));
        Files.writeString(docA.resolve("README.md"), "文档 A");
        Path docB = Files.createDirectories(historicalRoot.resolve("old-b"));
        Files.writeString(docB.resolve("README.md"), "文档 B");
        Files.writeString(docB.resolve("only-b.txt"), "仅文档 B");

        DingtalkExportDocument successA = document("11111111-aaaa", "项目:A",
                "[\"知识库\",\"项目:A\"]", docA.toString(), null, null);
        DingtalkExportDocument successB = document("22222222-bbbb", "项目?A",
                "[\"知识库\",\"项目?A\"]", docB.toString(), null, null);

        DocumentPackageResult result = service.packageExport(
                "del_zip_collision", outputRoot.toString(), List.of(successA, successB), List.of());

        try (ZipFile zipFile = new ZipFile(result.packagePath().toFile())) {
            List<? extends ZipEntry> entries = zipFile.stream().toList();
            assertThat(entries).extracting(ZipEntry::getName)
                    .containsExactlyInAnyOrder(
                            "知识库/项目_A/README.md",
                            "知识库/项目_A-22222222/README.md",
                            "知识库/项目_A-22222222/only-b.txt");
            assertThat(readEntry(zipFile, "知识库/项目_A/README.md")).isEqualTo("文档 A");
            assertThat(readEntry(zipFile, "知识库/项目_A-22222222/README.md")).isEqualTo("文档 B");
            assertThat(readEntry(zipFile, "知识库/项目_A-22222222/only-b.txt")).isEqualTo("仅文档 B");
        }
    }

    @Test
    void preservesPublishedZipAndDeletesPartFileWhenPackagingFails() throws IOException {
        Path packageDirectory = Files.createDirectories(tempDir.resolve(".packages"));
        Path packagePath = packageDirectory.resolve("del_zip_failed.zip");
        Files.writeString(packagePath, "previous package");
        DingtalkExportDocument missing = document("uuid-doc-a", "文档A", "[\"目录A\",\"文档A\"]",
                tempDir.resolve("missing").toString(), null, null);

        assertThatThrownBy(() -> service.packageExport(
                "del_zip_failed", tempDir.toString(), List.of(missing), List.of()))
                .isInstanceOf(BusinessException.class);

        assertThat(Files.readString(packagePath)).isEqualTo("previous package");
        assertThat(packageDirectory.resolve("del_zip_failed.zip.part")).doesNotExist();
    }

    @Test
    void deletesPartFileWhenInvalidLocalPathCausesRuntimeFailure() throws IOException {
        Path packageDirectory = Files.createDirectories(tempDir.resolve(".packages"));
        Path packagePath = packageDirectory.resolve("del_zip_invalid_path.zip");
        Files.writeString(packagePath, "previous package");
        DingtalkExportDocument invalid = document("uuid-doc-a", "文档A", "[\"文档A\"]",
                "\0", null, null);

        assertThatThrownBy(() -> service.packageExport(
                "del_zip_invalid_path", tempDir.toString(), List.of(invalid), List.of()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.DOCUMENT_DELIVERY_PACKAGE_FAILED);

        assertThat(Files.readString(packagePath)).isEqualTo("previous package");
        assertThat(packageDirectory.resolve("del_zip_invalid_path.zip.part")).doesNotExist();
    }

    @Test
    void publishesZipWithoutLeavingPartFile() throws IOException {
        Path documentRoot = Files.createDirectories(tempDir.resolve("文档A"));
        Files.writeString(documentRoot.resolve("README.md"), "文档 A");
        DingtalkExportDocument document = document("uuid-doc-a", "文档A", "[\"文档A\"]",
                documentRoot.toString(), null, null);

        DocumentPackageResult result = service.packageExport(
                "del_zip_atomic", tempDir.toString(), List.of(document), List.of());

        assertThat(result.packagePath()).exists();
        assertThat(tempDir.resolve(".packages/del_zip_atomic.zip.part")).doesNotExist();
    }

    @Test
    void rejectsOversizedPackageAndDeletesPartFile() throws IOException {
        DocumentDeliveryProperties properties = new DocumentDeliveryProperties();
        properties.setMaxPackageSizeBytes(1L);
        ZipDocumentPackageService limitedService = new ZipDocumentPackageService(properties);
        Path documentRoot = Files.createDirectories(tempDir.resolve("oversized"));
        Files.writeString(documentRoot.resolve("README.md"), "package exceeds one byte");
        DingtalkExportDocument document = document("uuid-oversized", "Oversized", "[\"Oversized\"]",
                documentRoot.toString(), null, null);

        assertThatThrownBy(() -> limitedService.packageExport(
                "del_zip_oversized", tempDir.toString(), List.of(document), List.of()))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_LIMIT_EXCEEDED));
        assertThat(tempDir.resolve(".packages/del_zip_oversized.zip.part")).doesNotExist();
        assertThat(tempDir.resolve(".packages/del_zip_oversized.zip")).doesNotExist();
    }

    private String readEntry(ZipFile zipFile, String entryName) throws IOException {
        try (var input = zipFile.getInputStream(zipFile.getEntry(entryName))) {
            return new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private DingtalkExportDocument document(String dentryUuid, String docName, String sourcePathJson, String localPath,
                                             String errorCode, String errorMessage) {
        DingtalkExportDocument document = new DingtalkExportDocument();
        document.setDentryUuid(dentryUuid);
        document.setDocName(docName);
        document.setSourcePathJson(sourcePathJson);
        document.setLocalPath(localPath);
        document.setErrorCode(errorCode);
        document.setErrorMessage(errorMessage);
        return document;
    }
}

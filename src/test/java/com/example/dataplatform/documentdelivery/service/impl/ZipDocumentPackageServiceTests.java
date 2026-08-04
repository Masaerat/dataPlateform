package com.example.dataplatform.documentdelivery.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.documentdelivery.domain.internal.DocumentPackageResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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

        DingtalkExportDocument successA = document("文档A", "[\"目录A\",\"文档A\"]", docA.toString(), null, null);
        DingtalkExportDocument successB = document("文档B", "[\"目录A\",\"文档B\"]", docB.toString(), null, null);
        DingtalkExportDocument failed = document("文档C", "[\"目录A\",\"文档C\"]", null,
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
        DingtalkExportDocument missing = document("文档A", "[\"目录A\",\"文档A\"]",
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

        DingtalkExportDocument successA = document("文档A", "[\"版本资料\",\"V1.6\",\"文档A\"]",
                docA.toString(), null, null);
        DingtalkExportDocument successB = document("文档B", "[\"版本资料\",\"V1.6\",\"文档B\"]",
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

    private DingtalkExportDocument document(String docName, String sourcePathJson, String localPath,
                                            String errorCode, String errorMessage) {
        DingtalkExportDocument document = new DingtalkExportDocument();
        document.setDocName(docName);
        document.setSourcePathJson(sourcePathJson);
        document.setLocalPath(localPath);
        document.setErrorCode(errorCode);
        document.setErrorMessage(errorMessage);
        return document;
    }
}

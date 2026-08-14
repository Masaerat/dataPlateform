package com.example.dataplatform.rag.component;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.domain.enums.RagSnapshotIssueCode;
import com.example.dataplatform.rag.domain.internal.RagSnapshotIssue;
import com.example.dataplatform.rag.domain.internal.RagSnapshotScanResult;
import com.example.dataplatform.rag.domain.internal.RagSourceCoverageFailure;
import com.example.dataplatform.rag.domain.internal.RagSourceDocument;
import com.example.dataplatform.rag.domain.internal.RagSourceExclusion;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagSnapshotReaderTests {
    @TempDir
    Path tempDirectory;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RagSnapshotReader reader = new RagSnapshotReader(objectMapper);

    @Test
    void scansMultipleWorkspacesAndPreservesReferenceOccurrences() throws Exception {
        Path exported = Files.createDirectories(tempDirectory.resolve("exported"));
        Path workspaceB = Files.createDirectories(exported.resolve("workspace-b"));
        Path workspaceA = Files.createDirectories(exported.resolve("workspace-a"));
        Path main = createDocument(workspaceA.resolve("Guide.adoc"), "main-uuid", "Main guide",
                "# Shared content", List.of("source warning"));
        Path firstReference = createDocument(main.resolve("references/Design"), "ref-1", "Design",
                "# Design", List.of());
        createDocument(firstReference.resolve("references/Details"), "ref-2", "Details",
                "# Details", List.of());
        createDocument(workspaceB.resolve("Copy.adoc"), "copy-uuid", "Copy",
                "# Shared content", List.of());
        writeReport(workspaceA, "Workspace A", "failed-uuid", "Missing sheet",
                List.of("Folder", "Missing sheet.xlsx"), "DINGTALK_EXPORT_FAILED");

        RagSnapshotScanResult result = reader.scan(exported);

        assertThat(result.documents()).extracting(RagSourceDocument::dentryUuid)
                .containsExactly("main-uuid", "ref-1", "ref-2", "copy-uuid");
        RagSourceDocument mainDocument = result.documents().get(0);
        assertThat(mainDocument.workspaceKey()).isEqualTo("workspace-a");
        assertThat(mainDocument.workspaceName()).isEqualTo("Workspace A");
        assertThat(mainDocument.relativePath()).isEqualTo("Guide.adoc");
        assertThat(mainDocument.markdown()).isEqualTo("# Shared content");
        assertThat(mainDocument.contentHash()).hasSize(64);
        assertThat(mainDocument.sourceWarnings()).containsExactly("source warning");
        assertThat(mainDocument.reference()).isFalse();
        assertThat(mainDocument.sourceDirectory()).isEqualTo(main.toAbsolutePath().normalize());

        RagSourceDocument first = result.documents().get(1);
        assertThat(first.reference()).isTrue();
        assertThat(first.parentDentryUuid()).isEqualTo("main-uuid");
        assertThat(first.referenceDepth()).isEqualTo(1);
        assertThat(first.relativePath()).isEqualTo("Guide.adoc/references/Design");

        RagSourceDocument second = result.documents().get(2);
        assertThat(second.parentDentryUuid()).isEqualTo("ref-1");
        assertThat(second.referenceDepth()).isEqualTo(2);
        assertThat(result.documents().get(3).contentHash()).isEqualTo(mainDocument.contentHash());

        assertThat(result.coverageFailures()).containsExactly(new RagSourceCoverageFailure(
                "workspace-a", "Workspace A", "failed-uuid", "Missing sheet",
                "Folder/Missing sheet.xlsx", "DINGTALK_EXPORT_FAILED"));
        assertThat(result.sourceExclusions()).containsExactly(new RagSourceExclusion(
                "workspace-a", "Workspace A", "excluded-uuid", "Unsupported table.able",
                "Folder/Unsupported table.able", "UNSUPPORTED_TOP_LEVEL_EXTENSION", ".able"));
        assertThat(result.issues()).isEmpty();
    }

    @Test
    void skipsBrokenDocumentsAndContinuesTheWorkspaceScan() throws Exception {
        Path exported = Files.createDirectories(tempDirectory.resolve("exported"));
        Path workspace = Files.createDirectories(exported.resolve("workspace"));
        createDocument(workspace.resolve("Healthy"), "healthy", "Healthy", "ok", List.of());

        Path incomplete = Files.createDirectories(workspace.resolve("Incomplete"));
        Files.writeString(incomplete.resolve("README.md"), "missing manifest");

        Path invalid = Files.createDirectories(workspace.resolve("Invalid"));
        Files.writeString(invalid.resolve("README.md"), "invalid manifest");
        Files.writeString(invalid.resolve("manifest.json"), "not-json");

        Path oversized = Files.createDirectories(workspace.resolve("Oversized"));
        Files.write(oversized.resolve("README.md"),
                new byte[(int) RagSnapshotReader.MAX_MARKDOWN_BYTES + 1]);
        writeManifest(oversized, "oversized", "Oversized", List.of());

        RagSnapshotScanResult result = reader.scan(exported);

        assertThat(result.documents()).extracting(RagSourceDocument::dentryUuid)
                .containsExactly("healthy");
        assertThat(result.issues()).extracting(RagSnapshotIssue::code)
                .containsExactly(
                        RagSnapshotIssueCode.INCOMPLETE_DOCUMENT,
                        RagSnapshotIssueCode.INVALID_MANIFEST,
                        RagSnapshotIssueCode.DOCUMENT_TOO_LARGE
                );
    }

    @Test
    void reportsAnUnreadableReferenceParentWithoutDroppingTheReference() throws Exception {
        Path exported = Files.createDirectories(tempDirectory.resolve("exported"));
        Path workspace = Files.createDirectories(exported.resolve("workspace"));
        Path parent = Files.createDirectories(workspace.resolve("BrokenParent"));
        Files.writeString(parent.resolve("README.md"), "broken");
        Files.writeString(parent.resolve("manifest.json"), "{}");
        createDocument(parent.resolve("references/ReadableChild"), "child", "Child", "child", List.of());

        RagSnapshotScanResult result = reader.scan(exported);

        assertThat(result.documents()).hasSize(1);
        assertThat(result.documents().getFirst().reference()).isTrue();
        assertThat(result.documents().getFirst().referenceDepth()).isEqualTo(1);
        assertThat(result.documents().getFirst().parentDentryUuid()).isNull();
        assertThat(result.issues()).extracting(RagSnapshotIssue::code)
                .containsExactly(RagSnapshotIssueCode.INVALID_MANIFEST,
                        RagSnapshotIssueCode.PARENT_DOCUMENT_UNAVAILABLE);
    }

    @Test
    void skipsAssetAndAttachmentTrees() throws Exception {
        Path exported = Files.createDirectories(tempDirectory.resolve("exported"));
        Path document = createDocument(exported.resolve("workspace/Document"),
                "document", "Document", "content", List.of());
        createDocument(document.resolve("assets/FakeDocument"), "asset", "Asset", "asset", List.of());
        createDocument(document.resolve("attachments/FakeDocument"), "attachment", "Attachment",
                "attachment", List.of());

        RagSnapshotScanResult result = reader.scan(exported);

        assertThat(result.documents()).extracting(RagSourceDocument::dentryUuid)
                .containsExactly("document");
    }

    @Test
    void recordsInvalidExportReportAndStillReturnsDocuments() throws Exception {
        Path exported = Files.createDirectories(tempDirectory.resolve("exported"));
        Path workspace = Files.createDirectories(exported.resolve("workspace"));
        createDocument(workspace.resolve("Document"), "document", "Document", "content", List.of());
        Files.writeString(workspace.resolve("_export-report.json"), "not-json");

        RagSnapshotScanResult result = reader.scan(exported);

        assertThat(result.documents()).hasSize(1);
        assertThat(result.coverageFailures()).isEmpty();
        assertThat(result.issues()).extracting(RagSnapshotIssue::code)
                .containsExactly(RagSnapshotIssueCode.INVALID_EXPORT_REPORT);
    }

    @Test
    void rejectsMissingRoot() {
        Path missing = tempDirectory.resolve("missing");

        assertThatThrownBy(() -> reader.scan(missing))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("not a readable directory")
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(ErrorCode.RAG_SNAPSHOT_ROOT_INVALID));
    }

    private Path createDocument(Path directory,
                                String dentryUuid,
                                String docName,
                                String markdown,
                                List<String> warnings) throws Exception {
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("README.md"), markdown, StandardCharsets.UTF_8);
        writeManifest(directory, dentryUuid, docName, warnings);
        return directory;
    }

    private void writeManifest(Path directory,
                               String dentryUuid,
                               String docName,
                               List<String> warnings) throws Exception {
        objectMapper.writeValue(directory.resolve("manifest.json").toFile(), java.util.Map.of(
                "docName", docName,
                "dentryUuid", dentryUuid,
                "warnings", warnings
        ));
    }

    private void writeReport(Path workspace,
                             String workspaceName,
                             String dentryUuid,
                             String docName,
                             List<String> sourcePath,
                             String errorCode) throws Exception {
        objectMapper.writeValue(workspace.resolve("_export-report.json").toFile(), java.util.Map.of(
                "workspaceName", workspaceName,
                "excludedDocuments", List.of(java.util.Map.of(
                        "dentryUuid", "excluded-uuid",
                        "docName", "Unsupported table.able",
                        "sourcePath", List.of("Folder", "Unsupported table.able"),
                        "reasonCode", "UNSUPPORTED_TOP_LEVEL_EXTENSION",
                        "extension", ".able"
                )),
                "failedDocuments", List.of(java.util.Map.of(
                        "dentryUuid", dentryUuid,
                        "docName", docName,
                        "sourcePath", sourcePath,
                        "errorCode", errorCode
                ))
        ));
    }
}

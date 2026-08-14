package com.example.dataplatform.dingtalk.service.cache;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.component.file.LocalExportWriter;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportJob;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.domain.internal.MarkdownConversionResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReadableDocumentSnapshotPublisherTests {
    @TempDir
    Path tempDir;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final LocalExportWriter writer = new LocalExportWriter();
    private final ReadableDocumentSnapshotPublisher publisher = new ReadableDocumentSnapshotPublisher(
            objectMapper, new DocumentCacheValidator(objectMapper));

    @Test
    void publishesUsableDocumentsAndSeparatesExclusionsFromFailures() throws Exception {
        Path output = tempDir.resolve("output");
        DingtalkExportDocument success = cachedDocument(output, "doc-1", "Guide",
                List.of("Engineering", "Guide"), DingtalkExportDocumentStatus.SUCCESS, "guide content");
        DingtalkExportDocument skipped = cachedDocument(output, "doc-2", "Checklist",
                List.of("Operations", "Checklist"), DingtalkExportDocumentStatus.SKIPPED, "checklist content");
        DingtalkExportDocument failed = document("doc-3", "Broken",
                List.of("Engineering", "Broken"), DingtalkExportDocumentStatus.FAILED, null);
        failed.setErrorCode("DINGTALK_EXPORT_DOWNLOAD_FAILED");
        DingtalkExportDocument excluded = document("doc-4", "Rules.ABLE",
                List.of("Engineering", "Rules.ABLE"),
                DingtalkExportDocumentStatus.EXCLUDED, null);
        Path stale = output.resolve("exported/Workspace/stale.txt");
        Files.createDirectories(stale.getParent());
        Files.writeString(stale, "stale");

        Path target = publisher.publish(job(output, "exp-root", "Workspace", List.of()),
                List.of(success, skipped, failed, excluded));

        assertThat(target).isEqualTo(output.resolve("exported/Workspace").toAbsolutePath().normalize());
        assertThat(target.resolve("Engineering/Guide/README.md")).hasContent("guide content");
        assertThat(target.resolve("Operations/Checklist/README.md")).hasContent("checklist content");
        assertThat(target.resolve("Engineering/Broken")).doesNotExist();
        assertThat(target.resolve("Engineering/Rules.ABLE")).doesNotExist();
        assertThat(stale).doesNotExist();
        assertThat(Path.of(success.getLocalPath()).resolve("README.md")).hasContent("guide content");

        JsonNode report = objectMapper.readTree(target.resolve("_export-report.json").toFile());
        assertThat(report.path("publishedDocuments").asInt()).isEqualTo(2);
        assertThat(report.path("excludedDocuments")).hasSize(1);
        assertThat(report.path("excludedDocuments").get(0).path("reasonCode").asText())
                .isEqualTo("UNSUPPORTED_TOP_LEVEL_EXTENSION");
        assertThat(report.path("excludedDocuments").get(0).path("extension").asText())
                .isEqualTo(".able");
        assertThat(report.path("failedDocuments")).hasSize(1);
        assertThat(report.path("failedDocuments").get(0).path("errorCode").asText())
                .isEqualTo("DINGTALK_EXPORT_DOWNLOAD_FAILED");
        assertThat(report.toString()).doesNotContain("errorMessage", "secret-download-url");
    }

    @Test
    void replacesOnlyConfiguredSubtreeAndKeepsOtherWorkspacesIsolated() throws Exception {
        Path output = tempDir.resolve("output");
        Path sibling = output.resolve("exported/Workspace/02_Experience/Old/README.md");
        Path otherWorkspace = output.resolve("exported/ProductWiki/Product/README.md");
        Path staleInScope = output.resolve("exported/Workspace/01_Standards/Stale/README.md");
        Files.createDirectories(sibling.getParent());
        Files.createDirectories(otherWorkspace.getParent());
        Files.createDirectories(staleInScope.getParent());
        Files.writeString(sibling, "sibling");
        Files.writeString(otherWorkspace, "other workspace");
        Files.writeString(staleInScope, "stale scope");
        DingtalkExportDocument document = cachedDocument(output, "doc-1", "Java",
                List.of("01_Standards", "Backend", "Java"),
                DingtalkExportDocumentStatus.SUCCESS, "java standard");

        publisher.publish(job(output, "exp-subtree", "Workspace", List.of("01_Standards")),
                List.of(document));

        assertThat(output.resolve("exported/Workspace/01_Standards/Backend/Java/README.md"))
                .hasContent("java standard");
        assertThat(staleInScope).doesNotExist();
        assertThat(sibling).hasContent("sibling");
        assertThat(otherWorkspace).hasContent("other workspace");
    }

    @Test
    void rejectsExcludedStatusWithoutARecognizedScopeRule() throws Exception {
        Path output = tempDir.resolve("output");
        DingtalkExportDocument excluded = document("doc-ordinary", "Guide.adoc",
                List.of("Guide.adoc"), DingtalkExportDocumentStatus.EXCLUDED, null);

        assertThatThrownBy(() -> publisher.publish(
                job(output, "exp-invalid-exclusion", "Workspace", List.of()),
                List.of(excluded)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("no supported exclusion rule");
        assertThat(output.resolve("exported/Workspace")).doesNotExist();
    }

    @Test
    void resolvesSanitizedDocumentNameCollisionsDeterministically() throws Exception {
        Path output = tempDir.resolve("output");
        DingtalkExportDocument first = cachedDocument(output, "doc-a", "A:B", List.of("A:B"),
                DingtalkExportDocumentStatus.SUCCESS, "first");
        DingtalkExportDocument second = cachedDocument(output, "doc-b", "A?B", List.of("A?B"),
                DingtalkExportDocumentStatus.SUCCESS, "second");

        Path target = publisher.publish(job(output, "exp-collision", "Workspace", List.of()),
                List.of(second, first));

        assertThat(target.resolve("A_B/README.md")).hasContent("first");
        List<Path> documentDirectories;
        try (var paths = Files.list(target)) {
            documentDirectories = paths.filter(Files::isDirectory).toList();
        }
        assertThat(documentDirectories).hasSize(2);
        assertThat(documentDirectories).anySatisfy(path -> {
            assertThat(path.getFileName().toString()).startsWith("A_B__");
            assertThat(path.resolve("README.md")).hasContent("second");
        });
        JsonNode report = objectMapper.readTree(target.resolve("_export-report.json").toFile());
        assertThat(report.path("pathCollisions")).hasSize(1);
    }

    @Test
    void isolatesWorkspaceNamesThatSanitizeToTheSameDirectory() throws Exception {
        Path output = tempDir.resolve("output");
        DingtalkExportDocument first = cachedDocument(output, "doc-a", "First", List.of("First"),
                DingtalkExportDocumentStatus.SUCCESS, "first workspace");
        DingtalkExportDocument second = cachedDocument(output, "doc-b", "Second", List.of("Second"),
                DingtalkExportDocumentStatus.SUCCESS, "second workspace");

        Path firstTarget = publisher.publish(job(output, "exp-a", "A:B", List.of()), List.of(first));
        Path secondTarget = publisher.publish(job(output, "exp-b", "A?B", List.of()), List.of(second));

        assertThat(firstTarget).isNotEqualTo(secondTarget);
        assertThat(firstTarget.getFileName().toString()).startsWith("A_B__");
        assertThat(secondTarget.getFileName().toString()).startsWith("A_B__");
        assertThat(firstTarget.resolve("First/README.md")).hasContent("first workspace");
        assertThat(secondTarget.resolve("Second/README.md")).hasContent("second workspace");
    }

    @Test
    void rejectsDocumentPathOutsideCanonicalCache() throws Exception {
        Path output = tempDir.resolve("output");
        Path outside = tempDir.resolve("outside/doc-1/version");
        writeCache(outside, "doc-1", "outside");
        DingtalkExportDocument document = document("doc-1", "Outside", List.of("Outside"),
                DingtalkExportDocumentStatus.SUCCESS, outside.toString());

        assertThatThrownBy(() -> publisher.publish(
                job(output, "exp-invalid", "Workspace", List.of()), List.of(document)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("outside trusted root");
        assertThat(output.resolve("exported/Workspace")).doesNotExist();
    }

    @Test
    void rejectsSymbolicLinksInsideCachedDocument() throws Exception {
        Path output = tempDir.resolve("output");
        DingtalkExportDocument document = cachedDocument(output, "doc-1", "Linked",
                List.of("Linked"), DingtalkExportDocumentStatus.SUCCESS, "content");
        Path external = tempDir.resolve("external.txt");
        Files.writeString(external, "external");
        try {
            Files.createSymbolicLink(Path.of(document.getLocalPath()).resolve("linked.txt"), external);
        } catch (UnsupportedOperationException | java.io.IOException exception) {
            Assumptions.abort("Current filesystem does not allow symbolic link creation");
        }

        assertThatThrownBy(() -> publisher.publish(
                job(output, "exp-link", "Workspace", List.of()), List.of(document)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("symbolic link");
        assertThat(external).hasContent("external");
    }

    private DingtalkExportJob job(Path output, String jobId, String workspace, List<String> folderPath)
            throws Exception {
        DingtalkExportJob job = new DingtalkExportJob();
        job.setJobId(jobId);
        job.setWikiPath(String.join("/", concat(List.of(workspace), folderPath)));
        job.setWorkspaceName(workspace);
        job.setFolderPathJson(objectMapper.writeValueAsString(folderPath));
        job.setOutputDirectory(output.toString());
        return job;
    }

    private DingtalkExportDocument cachedDocument(Path output,
                                                  String uuid,
                                                  String name,
                                                  List<String> sourcePath,
                                                  DingtalkExportDocumentStatus status,
                                                  String content) throws Exception {
        Path directory = output.resolve("cache/workspace-cache").resolve(uuid).resolve("version-1");
        writeCache(directory, uuid, content);
        return document(uuid, name, sourcePath, status, directory.toString());
    }

    private void writeCache(Path directory, String uuid, String content) throws Exception {
        writer.prepareDocumentDirectory(directory);
        writer.writeDocument(directory, uuid, uuid, new MarkdownConversionResult(content, 0, List.of()));
    }

    private DingtalkExportDocument document(String uuid,
                                            String name,
                                            List<String> sourcePath,
                                            DingtalkExportDocumentStatus status,
                                            String localPath) throws Exception {
        DingtalkExportDocument document = new DingtalkExportDocument();
        document.setDentryUuid(uuid);
        document.setDocName(name);
        document.setSourcePathJson(objectMapper.writeValueAsString(sourcePath));
        document.setStatus(status);
        document.setLocalPath(localPath);
        return document;
    }

    private List<String> concat(List<String> first, List<String> second) {
        java.util.ArrayList<String> result = new java.util.ArrayList<>(first);
        result.addAll(second);
        return result;
    }
}

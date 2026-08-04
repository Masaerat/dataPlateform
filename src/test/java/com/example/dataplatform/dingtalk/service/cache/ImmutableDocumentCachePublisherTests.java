package com.example.dataplatform.dingtalk.service.cache;

import com.example.dataplatform.component.file.LocalExportWriter;
import com.example.dataplatform.dingtalk.domain.internal.MarkdownConversionResult;
import com.example.dataplatform.dingtalk.domain.internal.PublishedDocumentCache;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImmutableDocumentCachePublisherTests {
    @TempDir
    Path tempDir;

    private final LocalExportWriter writer = new LocalExportWriter();
    private final ImmutableDocumentCachePublisher publisher =
            new ImmutableDocumentCachePublisher(new DocumentCacheValidator(new ObjectMapper()));

    @Test
    void concurrentlyPublishesSameDocumentToDifferentImmutableVersions() throws Exception {
        Path outputRoot = tempDir.resolve("output");
        Path cacheRoot = outputRoot.resolve("cache");
        Path stagingV1 = writer.resolveStagingDirectory(outputRoot, "exp-v1", "doc-1");
        Path stagingV2 = writer.resolveStagingDirectory(outputRoot, "exp-v2", "doc-1");
        writeDocument(stagingV1, "版本一");
        writeDocument(stagingV2, "版本二");

        CompletableFuture<PublishedDocumentCache> first = CompletableFuture.supplyAsync(() ->
                publisher.publish(stagingV1, cacheRoot, "workspace", "doc-1", "v1",
                        LocalDateTime.parse("2026-07-29T11:00:00")));
        CompletableFuture<PublishedDocumentCache> second = CompletableFuture.supplyAsync(() ->
                publisher.publish(stagingV2, cacheRoot, "workspace", "doc-1", "v2",
                        LocalDateTime.parse("2026-07-29T12:00:00")));

        PublishedDocumentCache publishedV1 = first.join();
        PublishedDocumentCache publishedV2 = second.join();

        assertThat(stagingV1).isNotEqualTo(stagingV2);
        assertThat(publishedV1.path()).isNotEqualTo(publishedV2.path());
        assertThat(publishedV1.path()).isDirectory().startsWith(cacheRoot);
        assertThat(publishedV2.path()).isDirectory().startsWith(cacheRoot);
        assertThat(publishedV1.versionKey()).hasSize(16);
        assertThat(publishedV2.versionKey()).hasSize(16);
        assertThat(publishedV1.path().resolve("README.md")).hasContent("版本一");
        assertThat(publishedV2.path().resolve("README.md")).hasContent("版本二");
        assertThat(stagingV1).doesNotExist();
        assertThat(stagingV2).doesNotExist();
    }

    @Test
    void concurrentlyReusesFirstPublishedContentForSameImmutableVersion() throws Exception {
        Path outputRoot = tempDir.resolve("output");
        Path cacheRoot = outputRoot.resolve("cache");
        Path firstStaging = writer.resolveStagingDirectory(outputRoot, "exp-first", "doc-1");
        Path secondStaging = writer.resolveStagingDirectory(outputRoot, "exp-second", "doc-1");
        writeDocument(firstStaging, "first concurrent content");
        writeDocument(secondStaging, "second concurrent content");
        CountDownLatch start = new CountDownLatch(1);

        CompletableFuture<PublishedDocumentCache> first = CompletableFuture.supplyAsync(() -> {
            await(start);
            return publisher.publish(firstStaging, cacheRoot, "workspace", "doc-1", "v1",
                    LocalDateTime.parse("2026-07-29T12:00:00"));
        });
        CompletableFuture<PublishedDocumentCache> second = CompletableFuture.supplyAsync(() -> {
            await(start);
            return publisher.publish(secondStaging, cacheRoot, "workspace", "doc-1", "v1",
                    LocalDateTime.parse("2026-07-29T12:00:00"));
        });
        start.countDown();

        PublishedDocumentCache firstResult = first.join();
        PublishedDocumentCache secondResult = second.join();
        assertThat(secondResult.path()).isEqualTo(firstResult.path());
        assertThat(Files.readString(firstResult.path().resolve("README.md")))
                .isIn("first concurrent content", "second concurrent content");
        assertThat(firstStaging).doesNotExist();
        assertThat(secondStaging).doesNotExist();
    }

    @Test
    void reusesExistingImmutableVersionWithoutReplacingPublishedContent() throws Exception {
        Path outputRoot = tempDir.resolve("output");
        Path cacheRoot = outputRoot.resolve("cache");
        Path firstStaging = writer.resolveStagingDirectory(outputRoot, "exp-first", "doc-1");
        Path secondStaging = writer.resolveStagingDirectory(outputRoot, "exp-second", "doc-1");
        writeDocument(firstStaging, "首次发布");
        writeDocument(secondStaging, "重复发布不应覆盖");
        LocalDateTime updatedAt = LocalDateTime.parse("2026-07-29T12:00:00");

        PublishedDocumentCache first = publisher.publish(
                firstStaging, cacheRoot, "workspace", "doc-1", "v2", updatedAt);
        PublishedDocumentCache second = publisher.publish(
                secondStaging, cacheRoot, "workspace", "doc-1", "v2", updatedAt);

        assertThat(second.path()).isEqualTo(first.path());
        assertThat(first.path().resolve("README.md")).hasContent("首次发布");
        assertThat(secondStaging).doesNotExist();
    }

    @Test
    void reusesSameVersionWhenRemoteTimesDifferOnlyBelowDatabasePrecision() throws Exception {
        Path outputRoot = tempDir.resolve("output");
        Path cacheRoot = outputRoot.resolve("cache");
        Path firstStaging = writer.resolveStagingDirectory(outputRoot, "exp-first", "doc-1");
        Path secondStaging = writer.resolveStagingDirectory(outputRoot, "exp-second", "doc-1");
        writeDocument(firstStaging, "首次发布");
        writeDocument(secondStaging, "同一秒重复发布");

        PublishedDocumentCache first = publisher.publish(
                firstStaging, cacheRoot, "workspace", "doc-1", "v1",
                LocalDateTime.parse("2026-07-29T12:00:00.123"));
        PublishedDocumentCache second = publisher.publish(
                secondStaging, cacheRoot, "workspace", "doc-1", "v1",
                LocalDateTime.parse("2026-07-29T12:00:00.987"));

        assertThat(second.path()).isEqualTo(first.path());
        assertThat(second.versionKey()).isEqualTo(first.versionKey());
        assertThat(first.path().resolve("README.md")).hasContent("首次发布");
    }

    @Test
    void rejectsSourceDirectoryOutsideManagedStagingRoot() throws Exception {
        Path outputRoot = tempDir.resolve("output");
        Path cacheRoot = outputRoot.resolve("cache");
        Path unmanagedDirectory = tempDir.resolve("unmanaged/doc-1");
        writeDocument(unmanagedDirectory, "不应发布");

        assertThatThrownBy(() -> publisher.publish(
                unmanagedDirectory, cacheRoot, "workspace", "doc-1", "v1",
                LocalDateTime.parse("2026-07-29T12:00:00")))
                .isInstanceOf(com.example.dataplatform.common.exception.BusinessException.class)
                .hasMessageContaining("staging");

        assertThat(unmanagedDirectory).isDirectory();
    }

    @Test
    void keepsSanitizationCollisionsInDifferentWorkspaceDirectories() throws Exception {
        Path outputRoot = tempDir.resolve("output");
        Path cacheRoot = outputRoot.resolve("cache");
        Path firstStaging = writer.resolveStagingDirectory(outputRoot, "exp-first", "doc-1");
        Path secondStaging = writer.resolveStagingDirectory(outputRoot, "exp-second", "doc-1");
        writeDocument(firstStaging, "workspace A:B");
        writeDocument(secondStaging, "workspace A?B");

        PublishedDocumentCache first = publisher.publish(firstStaging, cacheRoot, "A:B", "doc-1", "v1", null);
        PublishedDocumentCache second = publisher.publish(secondStaging, cacheRoot, "A?B", "doc-1", "v1", null);

        assertThat(second.path()).isNotEqualTo(first.path());
        assertThat(first.path().resolve("README.md")).hasContent("workspace A:B");
        assertThat(second.path().resolve("README.md")).hasContent("workspace A?B");
    }

    @Test
    void rejectsExistingPublishedVersionThatIsSymbolicLink() throws Exception {
        Path outputRoot = tempDir.resolve("output");
        Path cacheRoot = outputRoot.resolve("cache");
        Path firstStaging = writer.resolveStagingDirectory(outputRoot, "exp-first", "doc-1");
        writeDocument(firstStaging, "published");
        PublishedDocumentCache first = publisher.publish(
                firstStaging, cacheRoot, "workspace", "doc-1", "v1", null);
        Path external = tempDir.resolve("external-published");
        writeDocument(external, "external");
        deleteDirectory(first.path());
        try {
            Files.createSymbolicLink(first.path(), external);
        } catch (UnsupportedOperationException | java.io.IOException exception) {
            Assumptions.abort("当前文件系统不支持创建符号链接");
        }
        Path secondStaging = writer.resolveStagingDirectory(outputRoot, "exp-second", "doc-1");
        writeDocument(secondStaging, "second");

        assertThatThrownBy(() -> publisher.publish(
                secondStaging, cacheRoot, "workspace", "doc-1", "v1", null))
                .isInstanceOf(com.example.dataplatform.common.exception.BusinessException.class);
        assertThat(external.resolve("README.md")).hasContent("external");
    }

    private void writeDocument(Path stagingDirectory, String content) throws Exception {
        writer.prepareDocumentDirectory(stagingDirectory);
        writer.writeDocument(stagingDirectory, "文档一", "doc-1",
                new MarkdownConversionResult(content, 0, List.of()));
        assertThat(Files.isRegularFile(stagingDirectory.resolve("manifest.json"))).isTrue();
    }

    private void deleteDirectory(Path directory) throws Exception {
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    private void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(exception);
        }
    }
}

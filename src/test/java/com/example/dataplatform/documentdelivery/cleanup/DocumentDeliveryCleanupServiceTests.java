package com.example.dataplatform.documentdelivery.cleanup;

import com.example.dataplatform.DataPlatformApplication;
import com.example.dataplatform.config.DocumentDeliveryProperties;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.documentdelivery.domain.entity.DocumentDeliveryJob;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentDeliveryStatus;
import com.example.dataplatform.documentdelivery.mapper.DocumentDeliveryJobMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class DocumentDeliveryCleanupServiceTests {
    @TempDir
    Path tempDir;

    @Test
    void deletesOnlyExpiredPackageAndMarksJobExpired() throws Exception {
        Path outputRoot = Files.createDirectories(tempDir.resolve("delivery-output"));
        Path packages = Files.createDirectories(outputRoot.resolve(".packages"));
        Path expiredZip = Files.writeString(packages.resolve("expired.zip"), "expired");
        Path activeZip = Files.writeString(packages.resolve("active.zip"), "active");
        Path sharedCache = Files.writeString(outputRoot.resolve("shared-cache.md"), "must remain");
        LocalDateTime now = LocalDateTime.of(2026, 8, 5, 12, 0);
        InMemoryJobMapper mapper = new InMemoryJobMapper(List.of(
                job("del_expired", expiredZip, now.minusMinutes(1)),
                job("del_active", activeZip, now.plusMinutes(1))
        ));
        DocumentDeliveryProperties properties = new DocumentDeliveryProperties();
        DingtalkExportProperties exportProperties = new DingtalkExportProperties();
        exportProperties.setDeliveryOutputDirectory(outputRoot.toString());
        DocumentDeliveryCleanupService service = new DocumentDeliveryCleanupService(mapper, properties, exportProperties);

        assertThat(service.cleanupExpired(now)).isEqualTo(1);
        assertThat(expiredZip).doesNotExist();
        assertThat(mapper.jobs.getFirst().getStatus()).isEqualTo(DocumentDeliveryStatus.EXPIRED);
        assertThat(activeZip).exists();
        assertThat(sharedCache).exists();
    }

    @Test
    void enablesScheduledCleanupInApplicationConfiguration() {
        assertThat(DataPlatformApplication.class.isAnnotationPresent(EnableScheduling.class)).isTrue();
    }

    @Test
    void keepsZipOutsideOutputRootWhenPackagePathUsesDirectoryLink() throws Exception {
        Path outputRoot = Files.createDirectories(tempDir.resolve("delivery-output"));
        Path packages = Files.createDirectories(outputRoot.resolve(".packages"));
        Path outside = Files.createDirectories(tempDir.resolve("outside"));
        Path victim = Files.writeString(outside.resolve("victim.zip"), "must remain");
        createSymbolicLinkOrSkip(packages.resolve("escape"), outside);
        LocalDateTime now = LocalDateTime.of(2026, 8, 5, 12, 0);
        InMemoryJobMapper mapper = new InMemoryJobMapper(List.of(
                job("del_escape", packages.resolve("escape/victim.zip"), now.minusMinutes(1))
        ));

        cleanupService(mapper, outputRoot).cleanupExpired(now);

        assertThat(victim).exists();
        assertThat(mapper.jobs.getFirst().getStatus()).isEqualTo(DocumentDeliveryStatus.SUCCESS);
    }

    @Test
    void keepsExternalArtifactsWhenManagedRootsAreLinks() throws Exception {
        Path outputRoot = Files.createDirectories(tempDir.resolve("delivery-output"));
        Path outsidePackages = Files.createDirectories(tempDir.resolve("outside-packages"));
        Path outsideStaging = Files.createDirectories(tempDir.resolve("outside-staging"));
        Path stalePart = Files.writeString(outsidePackages.resolve("stale.zip.part"), "must remain");
        Path staleStaging = Files.createDirectories(outsideStaging.resolve("stale-job"));
        Files.writeString(staleStaging.resolve("README.md"), "must remain");
        LocalDateTime now = LocalDateTime.of(2026, 8, 5, 12, 0);
        FileTime staleTime = FileTime.from(now.minusHours(25).atZone(ZoneId.systemDefault()).toInstant());
        Files.setLastModifiedTime(stalePart, staleTime);
        Files.setLastModifiedTime(staleStaging, staleTime);
        createSymbolicLinkOrSkip(outputRoot.resolve(".packages"), outsidePackages);
        createSymbolicLinkOrSkip(outputRoot.resolve(".staging"), outsideStaging);

        cleanupService(new InMemoryJobMapper(List.of()), outputRoot).cleanupExpired(now);

        assertThat(stalePart).exists();
        assertThat(staleStaging).exists();
    }

    @Test
    void continuesCleanupAfterMalformedPackagePath() throws Exception {
        Path outputRoot = Files.createDirectories(tempDir.resolve("delivery-output"));
        Path packages = Files.createDirectories(outputRoot.resolve(".packages"));
        Path validZip = Files.writeString(packages.resolve("valid.zip"), "expired");
        LocalDateTime now = LocalDateTime.of(2026, 8, 5, 12, 0);
        InMemoryJobMapper mapper = new InMemoryJobMapper(List.of(
                job("del_invalid", "\0", now.minusMinutes(1)),
                job("del_valid", validZip, now.minusMinutes(1))
        ));

        assertThatCode(() -> cleanupService(mapper, outputRoot).cleanupExpired(now))
                .doesNotThrowAnyException();
        assertThat(validZip).doesNotExist();
        assertThat(mapper.jobs.get(1).getStatus()).isEqualTo(DocumentDeliveryStatus.EXPIRED);
    }

    private DocumentDeliveryJob job(String deliveryId, Path packagePath, LocalDateTime expiresAt) {
        return job(deliveryId, packagePath.toString(), expiresAt);
    }

    private DocumentDeliveryJob job(String deliveryId, String packagePath, LocalDateTime expiresAt) {
        DocumentDeliveryJob job = new DocumentDeliveryJob();
        job.setDeliveryId(deliveryId);
        job.setStatus(DocumentDeliveryStatus.SUCCESS);
        job.setPackagePath(packagePath);
        job.setExpiresAt(expiresAt);
        return job;
    }

    private DocumentDeliveryCleanupService cleanupService(InMemoryJobMapper mapper, Path outputRoot) {
        DocumentDeliveryProperties properties = new DocumentDeliveryProperties();
        DingtalkExportProperties exportProperties = new DingtalkExportProperties();
        exportProperties.setDeliveryOutputDirectory(outputRoot.toString());
        return new DocumentDeliveryCleanupService(mapper, properties, exportProperties);
    }

    private void createSymbolicLinkOrSkip(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | SecurityException exception) {
            org.junit.jupiter.api.Assumptions.abort("当前文件系统不支持创建符号链接");
        }
    }

    private static class InMemoryJobMapper implements DocumentDeliveryJobMapper {
        private final List<DocumentDeliveryJob> jobs;

        private InMemoryJobMapper(List<DocumentDeliveryJob> jobs) {
            this.jobs = new ArrayList<>(jobs);
        }

        @Override
        public List<DocumentDeliveryJob> findExpiredSuccessfulJobs(LocalDateTime now) {
            return jobs.stream()
                    .filter(job -> job.getStatus() == DocumentDeliveryStatus.SUCCESS)
                    .filter(job -> !job.getExpiresAt().isAfter(now))
                    .toList();
        }

        @Override
        public int expireSuccessfulJob(String deliveryId, LocalDateTime now) {
            return jobs.stream()
                    .filter(job -> job.getDeliveryId().equals(deliveryId))
                    .filter(job -> job.getStatus() == DocumentDeliveryStatus.SUCCESS)
                    .filter(job -> !job.getExpiresAt().isAfter(now))
                    .findFirst()
                    .map(job -> {
                        job.setStatus(DocumentDeliveryStatus.EXPIRED);
                        return 1;
                    })
                    .orElse(0);
        }

        @Override
        public int insert(DocumentDeliveryJob job) {
            throw new UnsupportedOperationException();
        }

        @Override
        public DocumentDeliveryJob findByDeliveryIdAndClientId(String deliveryId, String clientId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public DocumentDeliveryJob findByClientIdAndIdempotencyKey(String clientId, String idempotencyKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int update(DocumentDeliveryJob job) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int failNonTerminalJobsUpdatedBefore(LocalDateTime cutoff, String errorCode, String message,
                                                    LocalDateTime finishedAt) {
            throw new UnsupportedOperationException();
        }
    }
}

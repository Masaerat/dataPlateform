package com.example.dataplatform.documentdelivery.cleanup;

import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.config.DocumentDeliveryProperties;
import com.example.dataplatform.documentdelivery.domain.entity.DocumentDeliveryJob;
import com.example.dataplatform.documentdelivery.mapper.DocumentDeliveryJobMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.Optional;

/**
 * 清理过期交付包及受控目录中的遗留临时文件。
 */
@Slf4j
@Service
public class DocumentDeliveryCleanupService {
    private final DocumentDeliveryJobMapper deliveryJobMapper;
    private final DocumentDeliveryProperties properties;
    private final DingtalkExportProperties exportProperties;

    public DocumentDeliveryCleanupService(DocumentDeliveryJobMapper deliveryJobMapper,
                                          DocumentDeliveryProperties properties,
                                          DingtalkExportProperties exportProperties) {
        this.deliveryJobMapper = deliveryJobMapper;
        this.properties = properties;
        this.exportProperties = exportProperties;
    }

    public int cleanupExpired(LocalDateTime now) {
        Path outputRoot;
        Path realOutputRoot;
        try {
            outputRoot = Path.of(exportProperties.getDeliveryOutputDirectory()).toAbsolutePath().normalize();
            realOutputRoot = outputRoot.toRealPath();
        } catch (IOException | RuntimeException exception) {
            log.warn("Skipping document delivery cleanup because output root is invalid", exception);
            return 0;
        }
        Optional<ManagedDirectory> packageRoot = managedDirectory(outputRoot, realOutputRoot, ".packages");
        Optional<ManagedDirectory> stagingRoot = managedDirectory(outputRoot, realOutputRoot, ".staging");
        int cleaned = 0;
        for (DocumentDeliveryJob job : deliveryJobMapper.findExpiredSuccessfulJobs(now)) {
            cleaned += cleanupExpiredJob(job, packageRoot, now);
        }
        deleteStaleArtifacts(packageRoot, stagingRoot,
                now.minusHours(properties.getPackageRetentionHours()));
        return cleaned;
    }

    private int cleanupExpiredJob(DocumentDeliveryJob job, Optional<ManagedDirectory> packageRoot,
                                  LocalDateTime now) {
        try {
            Path packagePath = directPackageFile(job, packageRoot);
            if (packagePath == null) {
                log.warn("Skipping delivery package outside managed package directory, deliveryId={}", job.getDeliveryId());
                return 0;
            }
            Files.deleteIfExists(packagePath);
            return deliveryJobMapper.expireSuccessfulJob(job.getDeliveryId(), now);
        } catch (IOException | RuntimeException exception) {
            log.warn("Failed to clean expired delivery package, deliveryId={}", job.getDeliveryId(), exception);
            return 0;
        }
    }

    private Path directPackageFile(DocumentDeliveryJob job, Optional<ManagedDirectory> packageRoot) {
        if (packageRoot.isEmpty() || job.getPackagePath() == null || job.getPackagePath().isBlank()) {
            return null;
        }
        Path packagePath = Path.of(job.getPackagePath()).toAbsolutePath().normalize();
        if (!packagePath.getParent().equals(packageRoot.get().path())
                || packagePath.getFileName() == null
                || !packagePath.getFileName().toString().endsWith(".zip")) {
            return null;
        }
        return packagePath;
    }

    private Optional<ManagedDirectory> managedDirectory(Path outputRoot, Path realOutputRoot, String directoryName) {
        Path directory = outputRoot.resolve(directoryName).normalize();
        try {
            if (!directory.getParent().equals(outputRoot)
                    || Files.isSymbolicLink(directory)
                    || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
                return Optional.empty();
            }
            Path realDirectory = directory.toRealPath();
            if (!realDirectory.getParent().equals(realOutputRoot)
                    || !directoryName.equals(realDirectory.getFileName().toString())) {
                return Optional.empty();
            }
            return Optional.of(new ManagedDirectory(directory, realDirectory));
        } catch (IOException | RuntimeException exception) {
            log.warn("Skipping invalid document delivery cleanup directory, directory={}", directory, exception);
            return Optional.empty();
        }
    }

    private void deleteStaleArtifacts(Optional<ManagedDirectory> packageRoot, Optional<ManagedDirectory> stagingRoot,
                                      LocalDateTime cutoff) {
        deleteStaleChildren(packageRoot, cutoff, path -> path.getFileName().toString().endsWith(".part"));
        deleteStaleChildren(stagingRoot, cutoff, path -> true);
    }

    private void deleteStaleChildren(Optional<ManagedDirectory> root, LocalDateTime cutoff,
                                     java.util.function.Predicate<Path> selected) {
        if (root.isEmpty()) {
            return;
        }
        try (var children = Files.list(root.get().realPath())) {
            children.filter(selected).filter(path -> isOlderThan(path, cutoff)).forEach(this::deleteRecursively);
        } catch (IOException | RuntimeException exception) {
            log.warn("Failed to inspect document delivery cleanup directory, directory={}", root.get().path(), exception);
        }
    }

    private boolean isOlderThan(Path path, LocalDateTime cutoff) {
        try {
            return Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(
                    cutoff.atZone(java.time.ZoneId.systemDefault()).toInstant());
        } catch (IOException | RuntimeException exception) {
            log.warn("Failed to inspect document delivery artifact, path={}", path, exception);
            return false;
        }
    }

    private void deleteRecursively(Path path) {
        if (Files.isSymbolicLink(path)) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException | RuntimeException exception) {
                log.warn("Failed to delete stale document delivery link, path={}", path, exception);
            }
            return;
        }
        try (var paths = Files.walk(path)) {
            paths.sorted(Comparator.reverseOrder()).forEach(candidate -> {
                try {
                    Files.deleteIfExists(candidate);
                } catch (IOException | RuntimeException exception) {
                    log.warn("Failed to delete stale document delivery artifact, path={}", candidate, exception);
                }
            });
        } catch (IOException | RuntimeException exception) {
            log.warn("Failed to walk stale document delivery artifact, path={}", path, exception);
        }
    }

    private record ManagedDirectory(Path path, Path realPath) {
    }
}

package com.example.dataplatform.dingtalk.service.cache;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.common.util.SafePathUtil;
import com.example.dataplatform.dingtalk.domain.internal.PublishedDocumentCache;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 校验并原子发布任务级临时文档目录。
 */
@Service
public class ImmutableDocumentCachePublisher {
    private static final int LOCK_STRIPE_COUNT = 64;
    private static final ReentrantLock[] PUBLISH_LOCKS = createPublishLocks();

    private final DocumentCacheValidator cacheValidator;

    public ImmutableDocumentCachePublisher(DocumentCacheValidator cacheValidator) {
        this.cacheValidator = cacheValidator;
    }

    /**
     * 将完整 staging 目录发布为不可变版本缓存。
     */
    public PublishedDocumentCache publish(Path stagingDirectory,
                                          Path cacheRoot,
                                          String workspaceName,
                                          String dentryUuid,
                                          String remoteVersion,
                                          LocalDateTime remoteUpdatedAt) {
        Path normalizedStaging = stagingDirectory.toAbsolutePath().normalize();
        Path normalizedCacheRoot = cacheRoot.toAbsolutePath().normalize();
        validateManagedStaging(normalizedStaging, normalizedCacheRoot, dentryUuid);

        String versionKey = versionKey(normalizedStaging, remoteVersion, remoteUpdatedAt);
        String workspaceDirectory = cacheSegment(workspaceName);
        String documentDirectory = SafePathUtil.sanitizeName(dentryUuid);
        Path publishedDirectory = normalizedCacheRoot
                .resolve(workspaceDirectory)
                .resolve(documentDirectory)
                .resolve(versionKey)
                .normalize();
        if (!publishedDirectory.startsWith(normalizedCacheRoot)) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID,
                    "Published cache directory is outside cache root");
        }

        try {
            createSafeDirectories(normalizedCacheRoot, workspaceDirectory, documentDirectory);
            Path lockDirectory = createSafeDirectories(
                    normalizedCacheRoot, ".publish-locks", workspaceDirectory, documentDirectory);
            Path lockFile = lockDirectory.resolve(versionKey + ".lock");
            ReentrantLock processLock = PUBLISH_LOCKS[Math.floorMod(lockFile.hashCode(), LOCK_STRIPE_COUNT)];
            processLock.lock();
            try {
                rejectSymbolicLink(lockFile, "Publish lock");
                try (FileChannel channel = FileChannel.open(lockFile,
                        StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                     var ignored = channel.lock()) {
                    if (Files.exists(publishedDirectory, LinkOption.NOFOLLOW_LINKS)) {
                        return reusePublishedCache(normalizedStaging, normalizedCacheRoot,
                                publishedDirectory, dentryUuid, versionKey);
                    }
                    moveAtomically(normalizedStaging, publishedDirectory);
                    return new PublishedDocumentCache(publishedDirectory, versionKey);
                }
            } finally {
                processLock.unlock();
            }
        } catch (IOException exception) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_WRITE_FAILED,
                    "Failed to publish immutable document cache: " + exception.getMessage());
        }
    }

    private PublishedDocumentCache reusePublishedCache(Path stagingDirectory,
                                                        Path cacheRoot,
                                                        Path publishedDirectory,
                                                        String dentryUuid,
                                                        String versionKey) {
        cacheValidator.validate(publishedDirectory, cacheRoot, dentryUuid, "Published cache");
        deleteDirectory(stagingDirectory);
        return new PublishedDocumentCache(publishedDirectory, versionKey);
    }

    private void validateManagedStaging(Path stagingDirectory, Path cacheRoot, String dentryUuid) {
        Path outputRoot = cacheRoot.getParent();
        if (outputRoot == null) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID,
                    "Document cache root has no output root");
        }
        Path managedStagingRoot = outputRoot.resolve(".staging").normalize();
        String expectedDirectoryName = SafePathUtil.sanitizeName(dentryUuid);
        if (stagingDirectory.getFileName() == null
                || !expectedDirectoryName.equals(stagingDirectory.getFileName().toString())) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID,
                    "Document staging directory does not match dentryUuid");
        }
        cacheValidator.validate(stagingDirectory, managedStagingRoot, dentryUuid, "Document staging");
    }

    private String versionKey(Path stagingDirectory, String remoteVersion, LocalDateTime remoteUpdatedAt) {
        String versionPart = remoteVersion == null ? "" : remoteVersion;
        String updatedPart = remoteUpdatedAt == null
                ? ""
                : remoteUpdatedAt.truncatedTo(ChronoUnit.SECONDS).toString();
        String identity = versionPart + "\n" + updatedPart;
        if (versionPart.isBlank() && updatedPart.isBlank()) {
            Path jobDirectory = stagingDirectory.getParent();
            identity += "\n" + (jobDirectory == null ? stagingDirectory : jobDirectory.getFileName());
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(identity.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private void moveAtomically(Path source, Path target) throws IOException {
        Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
    }

    private Path createSafeDirectories(Path root, String... segments) throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            try {
                Files.createDirectory(root);
            } catch (java.nio.file.FileAlreadyExistsException ignored) {
                // 由下面的无跟随校验处理并发创建或链接替换。
            }
        }
        validatePhysicalDirectory(root, "Cache root");
        Path current = root;
        for (String segment : segments) {
            current = current.resolve(segment);
            if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                try {
                    Files.createDirectory(current);
                } catch (java.nio.file.FileAlreadyExistsException ignored) {
                    // 由下面的无跟随校验处理并发创建或链接替换。
                }
            }
            validatePhysicalDirectory(current, "Cache directory");
        }
        return current;
    }

    private void validatePhysicalDirectory(Path directory, String description) {
        if (Files.isSymbolicLink(directory)
                || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID,
                    description + " contains a symbolic link or non-directory entry");
        }
    }

    private void rejectSymbolicLink(Path path, String description) {
        if (Files.isSymbolicLink(path)) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID,
                    description + " must not be a symbolic link");
        }
    }

    private String cacheSegment(String value) {
        return SafePathUtil.sanitizeName(value) + "-" + shortHash(value == null ? "" : value);
    }

    private String shortHash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 8);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private static ReentrantLock[] createPublishLocks() {
        ReentrantLock[] locks = new ReentrantLock[LOCK_STRIPE_COUNT];
        for (int index = 0; index < locks.length; index++) {
            locks[index] = new ReentrantLock();
        }
        return locks;
    }

    private void deleteDirectory(Path directory) {
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException exception) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_WRITE_FAILED,
                    "Failed to clean reused document staging directory: " + exception.getMessage());
        }
    }
}

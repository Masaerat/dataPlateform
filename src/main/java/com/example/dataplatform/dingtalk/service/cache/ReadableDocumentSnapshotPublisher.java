package com.example.dataplatform.dingtalk.service.cache;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.common.util.SafePathUtil;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportJob;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.policy.DingtalkDocumentScopePolicy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/** Publishes the immutable cache as a human-readable DingTalk directory snapshot. */
@Service
public class ReadableDocumentSnapshotPublisher {
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final ConcurrentHashMap<String, ReentrantLock> WORKSPACE_LOCKS = new ConcurrentHashMap<>();

    private final ObjectMapper objectMapper;
    private final DocumentCacheValidator cacheValidator;
    private final DingtalkDocumentScopePolicy scopePolicy = new DingtalkDocumentScopePolicy();

    public ReadableDocumentSnapshotPublisher(ObjectMapper objectMapper,
                                             DocumentCacheValidator cacheValidator) {
        this.objectMapper = objectMapper;
        this.cacheValidator = cacheValidator;
    }

    public Path publish(DingtalkExportJob job, List<DingtalkExportDocument> documents) {
        Path outputRoot = Path.of(job.getOutputDirectory()).toAbsolutePath().normalize();
        Path cacheRoot = outputRoot.resolve("cache").normalize();
        List<String> scopePath = parsePath(job.getFolderPathJson(), "job folder path");
        String workspaceSegment = publishedScopeSegment(job.getWorkspaceName());
        Path exportedRoot = outputRoot.resolve("exported").normalize();
        Path workspaceRoot = exportedRoot.resolve(workspaceSegment).normalize();
        Path target = resolvePublishedScope(workspaceRoot, scopePath);
        ensureWithin(target, exportedRoot, "Readable snapshot target");

        String workspaceLockKey = outputRoot + "\n" + job.getWorkspaceName();
        ReentrantLock processLock = WORKSPACE_LOCKS.computeIfAbsent(workspaceLockKey, ignored -> new ReentrantLock());
        processLock.lock();
        try {
            return publishLocked(job, documents, outputRoot, cacheRoot, exportedRoot,
                    workspaceRoot, target, scopePath, workspaceSegment);
        } finally {
            processLock.unlock();
        }
    }

    private Path publishLocked(DingtalkExportJob job,
                               List<DingtalkExportDocument> documents,
                               Path outputRoot,
                               Path cacheRoot,
                               Path exportedRoot,
                               Path workspaceRoot,
                               Path target,
                               List<String> scopePath,
                               String workspaceSegment) {
        try {
            createSafeDirectoryChain(outputRoot, outputRoot.resolve(".readable-locks"));
            Path lockFile = outputRoot.resolve(".readable-locks")
                    .resolve(shortHash(job.getWorkspaceName()) + ".lock");
            rejectSymbolicLink(lockFile, "Readable snapshot lock");
            try (FileChannel channel = FileChannel.open(lockFile,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var ignored = channel.lock()) {
                Path jobStagingRoot = outputRoot.resolve(".readable-staging")
                        .resolve(SafePathUtil.sanitizeName(job.getJobId())).normalize();
                Path stagedScope = jobStagingRoot.resolve(workspaceSegment).resolve("scope").normalize();
                ensureWithin(stagedScope, outputRoot.resolve(".readable-staging"), "Readable staging directory");
                deleteManagedDirectory(jobStagingRoot, outputRoot.resolve(".readable-staging"));
                createSafeDirectoryChain(outputRoot, stagedScope);

                List<Map<String, Object>> collisions = new ArrayList<>();
                List<Map<String, Object>> exclusions = exclusionReport(documents);
                List<Map<String, Object>> failures = failureReport(documents);
                buildSnapshot(documents, scopePath, cacheRoot, stagedScope, collisions);
                writeReport(stagedScope, job, documents, exclusions, failures, collisions);

                createSafeDirectoryChain(outputRoot, exportedRoot);
                Path targetParent = target.getParent();
                if (targetParent == null) {
                    throw invalidPath("Readable snapshot target has no parent");
                }
                createSafeDirectoryChain(outputRoot, targetParent);
                if (!scopePath.isEmpty()) {
                    createSafeDirectoryChain(outputRoot, workspaceRoot);
                }
                replaceTarget(outputRoot, job, stagedScope, target);
                deleteManagedDirectory(jobStagingRoot, outputRoot.resolve(".readable-staging"));
                return target;
            }
        } catch (BusinessException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_WRITE_FAILED,
                    "Failed to publish readable document snapshot: " + exception.getMessage());
        }
    }

    private void buildSnapshot(List<DingtalkExportDocument> documents,
                               List<String> scopePath,
                               Path cacheRoot,
                               Path stagedScope,
                               List<Map<String, Object>> collisions) throws IOException {
        List<DocumentSource> sources = documents.stream()
                .filter(this::isUsable)
                .map(document -> toSource(document, scopePath, cacheRoot))
                .sorted(Comparator.comparing((DocumentSource source) -> String.join("\u0000", source.relativePath()))
                        .thenComparing(source -> source.document().getDentryUuid()))
                .toList();
        PathAllocator allocator = new PathAllocator(collisions);
        for (DocumentSource source : sources) {
            List<String> allocated = allocator.allocate(source.relativePath(), source.document().getDentryUuid());
            Path destination = resolveSegments(stagedScope, allocated);
            ensureWithin(destination, stagedScope, "Readable document destination");
            copyDirectory(source.cacheDirectory(), destination, stagedScope);
        }
    }

    private DocumentSource toSource(DingtalkExportDocument document,
                                    List<String> scopePath,
                                    Path cacheRoot) {
        if (document.getLocalPath() == null || document.getLocalPath().isBlank()) {
            throw invalidPath("Usable document has no cache path: " + document.getDentryUuid());
        }
        Path cacheDirectory = Path.of(document.getLocalPath()).toAbsolutePath().normalize();
        cacheValidator.validate(cacheDirectory, cacheRoot, document.getDentryUuid(), "Published cache");
        List<String> sourcePath = parsePath(document.getSourcePathJson(), "document source path");
        if (sourcePath.size() <= scopePath.size()
                || !sourcePath.subList(0, scopePath.size()).equals(scopePath)) {
            throw invalidPath("Document source path is outside the configured wiki path: "
                    + document.getDentryUuid());
        }
        return new DocumentSource(document, cacheDirectory,
                List.copyOf(sourcePath.subList(scopePath.size(), sourcePath.size())));
    }

    private void copyDirectory(Path source, Path destination, Path stagingRoot) throws IOException {
        try (var paths = Files.walk(source)) {
            for (Path item : paths.toList()) {
                if (Files.isSymbolicLink(item)) {
                    throw invalidPath("Published cache contains a symbolic link");
                }
                Path targetItem = destination.resolve(source.relativize(item)).normalize();
                ensureWithin(targetItem, stagingRoot, "Readable document content");
                if (Files.isDirectory(item, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(targetItem);
                } else if (Files.isRegularFile(item, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(targetItem.getParent());
                    Files.copy(item, targetItem, StandardCopyOption.COPY_ATTRIBUTES);
                } else {
                    throw invalidPath("Published cache contains an unsupported file entry");
                }
            }
        }
    }

    private void replaceTarget(Path outputRoot,
                               DingtalkExportJob job,
                               Path stagedScope,
                               Path target) throws IOException {
        Path backupRoot = outputRoot.resolve(".readable-backup").normalize();
        Path backup = backupRoot.resolve(SafePathUtil.sanitizeName(job.getJobId())).resolve("previous").normalize();
        ensureWithin(backup, backupRoot, "Readable snapshot backup");
        deleteManagedDirectory(backup.getParent(), backupRoot);
        boolean hadPrevious = Files.exists(target, LinkOption.NOFOLLOW_LINKS);
        if (hadPrevious) {
            validatePhysicalDirectory(target, "Existing readable snapshot");
            createSafeDirectoryChain(outputRoot, backup.getParent());
            moveDirectory(target, backup);
        }
        try {
            moveDirectory(stagedScope, target);
        } catch (IOException | RuntimeException exception) {
            if (hadPrevious && Files.exists(backup, LinkOption.NOFOLLOW_LINKS)
                    && !Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                moveDirectory(backup, target);
            }
            throw exception;
        }
        deleteManagedDirectory(backup.getParent(), backupRoot);
    }

    private void moveDirectory(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException exception) {
            Files.move(source, target);
        }
    }

    private void writeReport(Path stagedScope,
                             DingtalkExportJob job,
                             List<DingtalkExportDocument> documents,
                             List<Map<String, Object>> exclusions,
                             List<Map<String, Object>> failures,
                             List<Map<String, Object>> collisions) throws IOException {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("jobId", job.getJobId());
        report.put("wikiPath", job.getWikiPath());
        report.put("workspaceName", job.getWorkspaceName());
        report.put("folderPath", parsePath(job.getFolderPathJson(), "job folder path"));
        report.put("publishedAt", LocalDateTime.now().toString());
        report.put("totalDocuments", documents.size());
        report.put("publishedDocuments", documents.stream().filter(this::isUsable).count());
        report.put("excludedDocuments", exclusions);
        report.put("failedDocuments", failures);
        report.put("pathCollisions", collisions);
        objectMapper.writerWithDefaultPrettyPrinter()
                .writeValue(stagedScope.resolve("_export-report.json").toFile(), report);
    }

    private List<Map<String, Object>> exclusionReport(List<DingtalkExportDocument> documents) {
        return documents.stream()
                .filter(document -> document.getStatus() == DingtalkExportDocumentStatus.EXCLUDED)
                .sorted(Comparator.comparing(document -> nullSafe(document.getDentryUuid())))
                .map(document -> {
                    String extension = scopePolicy.excludedExtension(document.getDocName())
                            .orElseThrow(() -> invalidPath(
                                    "Excluded document has no supported exclusion rule: "
                                            + document.getDentryUuid()));
                    Map<String, Object> exclusion = new LinkedHashMap<>();
                    exclusion.put("dentryUuid", document.getDentryUuid());
                    exclusion.put("docName", document.getDocName());
                    exclusion.put("sourcePath", parsePath(
                            document.getSourcePathJson(), "document source path"));
                    exclusion.put("reasonCode",
                            DingtalkDocumentScopePolicy.UNSUPPORTED_TOP_LEVEL_EXTENSION);
                    exclusion.put("extension", extension);
                    return exclusion;
                })
                .toList();
    }

    private List<Map<String, Object>> failureReport(List<DingtalkExportDocument> documents) {
        return documents.stream()
                .filter(document -> document.getStatus() == DingtalkExportDocumentStatus.FAILED)
                .sorted(Comparator.comparing(document -> nullSafe(document.getDentryUuid())))
                .map(document -> {
                    Map<String, Object> failure = new LinkedHashMap<>();
                    failure.put("dentryUuid", document.getDentryUuid());
                    failure.put("docName", document.getDocName());
                    failure.put("sourcePath", parsePath(document.getSourcePathJson(), "document source path"));
                    failure.put("errorCode", document.getErrorCode());
                    return failure;
                })
                .toList();
    }

    private boolean isUsable(DingtalkExportDocument document) {
        return document.getStatus() == DingtalkExportDocumentStatus.SUCCESS
                || document.getStatus() == DingtalkExportDocumentStatus.SKIPPED;
    }

    private List<String> parsePath(String json, String description) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> path = objectMapper.readValue(json, STRING_LIST);
            if (path.stream().anyMatch(segment -> segment == null || segment.isBlank())) {
                throw invalidPath(description + " contains an empty segment");
            }
            return List.copyOf(path);
        } catch (JsonProcessingException exception) {
            throw invalidPath("Failed to parse " + description);
        }
    }

    private Path resolveSegments(Path root, List<String> segments) {
        Path result = root;
        for (String segment : segments) {
            result = result.resolve(SafePathUtil.sanitizeName(segment));
        }
        return result.normalize();
    }

    private Path resolvePublishedScope(Path root, List<String> segments) {
        Path result = root;
        for (String segment : segments) {
            result = result.resolve(publishedScopeSegment(segment));
        }
        return result.normalize();
    }

    private String publishedScopeSegment(String value) {
        String base = SafePathUtil.sanitizeName(value);
        String trimmed = value == null ? "" : value.trim();
        return base.equals(trimmed) ? base : base + "__" + shortHash(trimmed);
    }

    private void createSafeDirectoryChain(Path trustedRoot, Path directory) throws IOException {
        Path root = trustedRoot.toAbsolutePath().normalize();
        Path target = directory.toAbsolutePath().normalize();
        ensureWithin(target, root, "Managed readable directory");
        createDirectory(root);
        Path current = root;
        for (Path segment : root.relativize(target)) {
            current = current.resolve(segment);
            createDirectory(current);
        }
    }

    private void createDirectory(Path directory) throws IOException {
        if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
            try {
                Files.createDirectory(directory);
            } catch (FileAlreadyExistsException ignored) {
                // The physical check below handles concurrent creation or link replacement.
            }
        }
        validatePhysicalDirectory(directory, "Managed readable directory");
    }

    private void validatePhysicalDirectory(Path directory, String description) {
        if (Files.isSymbolicLink(directory)
                || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw invalidPath(description + " contains a symbolic link or non-directory entry");
        }
    }

    private void rejectSymbolicLink(Path path, String description) {
        if (Files.isSymbolicLink(path)) {
            throw invalidPath(description + " must not be a symbolic link");
        }
    }

    private void deleteManagedDirectory(Path directory, Path managedRoot) throws IOException {
        if (directory == null || !Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Path normalized = directory.toAbsolutePath().normalize();
        Path normalizedRoot = managedRoot.toAbsolutePath().normalize();
        ensureWithin(normalized, normalizedRoot, "Managed cleanup directory");
        if (normalized.equals(normalizedRoot)) {
            throw invalidPath("Refused to delete a managed root directory");
        }
        if (Files.isSymbolicLink(normalized)) {
            throw invalidPath("Managed cleanup directory must not be a symbolic link");
        }
        try (var paths = Files.walk(normalized)) {
            for (Path item : paths.sorted(Comparator.reverseOrder()).toList()) {
                if (Files.isSymbolicLink(item)) {
                    Files.delete(item);
                } else {
                    Files.deleteIfExists(item);
                }
            }
        }
    }

    private void ensureWithin(Path path, Path root, String description) {
        Path normalizedPath = path.toAbsolutePath().normalize();
        Path normalizedRoot = root.toAbsolutePath().normalize();
        if (!normalizedPath.startsWith(normalizedRoot)) {
            throw invalidPath(description + " is outside its managed root");
        }
    }

    private String shortHash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(nullSafe(value).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 8);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private BusinessException invalidPath(String message) {
        return new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID, message);
    }

    private record DocumentSource(DingtalkExportDocument document,
                                  Path cacheDirectory,
                                  List<String> relativePath) {
    }

    private final class PathAllocator {
        private final Map<String, Map<String, String>> allocations = new HashMap<>();
        private final Map<String, Map<String, String>> owners = new HashMap<>();
        private final List<Map<String, Object>> collisions;

        private PathAllocator(List<Map<String, Object>> collisions) {
            this.collisions = collisions;
            owners.computeIfAbsent("", ignored -> new HashMap<>())
                    .put("_export-report.json", "R:export-report");
        }

        private List<String> allocate(List<String> sourcePath, String dentryUuid) {
            List<String> allocatedPath = new ArrayList<>();
            String parentKey = "";
            for (int index = 0; index < sourcePath.size(); index++) {
                String raw = sourcePath.get(index);
                boolean document = index == sourcePath.size() - 1;
                String identity = document ? "D:" + nullSafe(dentryUuid) : "F:" + raw;
                Map<String, String> parentAllocations = allocations.computeIfAbsent(parentKey,
                        ignored -> new HashMap<>());
                Map<String, String> parentOwners = owners.computeIfAbsent(parentKey,
                        ignored -> new HashMap<>());
                String assigned = parentAllocations.get(identity);
                if (assigned == null) {
                    String base = SafePathUtil.sanitizeName(raw);
                    assigned = base;
                    String owner = parentOwners.get(assigned);
                    if (owner != null && !owner.equals(identity)) {
                        assigned = uniqueCollisionName(base, identity, parentOwners);
                        Map<String, Object> collision = new LinkedHashMap<>();
                        collision.put("sourcePath", sourcePath);
                        collision.put("originalName", raw);
                        collision.put("publishedName", assigned);
                        collision.put("dentryUuid", document ? dentryUuid : null);
                        collisions.add(collision);
                    }
                    parentAllocations.put(identity, assigned);
                    parentOwners.put(assigned, identity);
                }
                allocatedPath.add(assigned);
                parentKey += "/" + assigned;
            }
            return allocatedPath;
        }

        private String uniqueCollisionName(String base, String identity, Map<String, String> parentOwners) {
            String hash = shortHash(identity);
            String candidate = base + "__" + hash;
            int counter = 2;
            while (parentOwners.containsKey(candidate) && !identity.equals(parentOwners.get(candidate))) {
                candidate = base + "__" + hash + "_" + counter++;
            }
            return candidate;
        }
    }
}

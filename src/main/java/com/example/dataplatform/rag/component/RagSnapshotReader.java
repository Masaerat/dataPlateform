package com.example.dataplatform.rag.component;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.domain.enums.RagSnapshotIssueCode;
import com.example.dataplatform.rag.domain.internal.RagSnapshotIssue;
import com.example.dataplatform.rag.domain.internal.RagSnapshotScanResult;
import com.example.dataplatform.rag.domain.internal.RagSourceCoverageFailure;
import com.example.dataplatform.rag.domain.internal.RagSourceDocument;
import com.example.dataplatform.rag.domain.internal.RagSourceExclusion;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class RagSnapshotReader {
    public static final long MAX_MARKDOWN_BYTES = 2L * 1024 * 1024;
    public static final int MAX_DOCUMENT_OCCURRENCES = 100_000;

    private static final Set<String> SKIPPED_CONTENT_DIRECTORIES = Set.of("assets", "attachments");
    private static final String README_FILE = "README.md";
    private static final String MANIFEST_FILE = "manifest.json";
    private static final String EXPORT_REPORT_FILE = "_export-report.json";

    private final ObjectMapper objectMapper;

    public RagSnapshotReader(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public RagSnapshotScanResult scan(Path exportedRoot) {
        Path root = validateRoot(exportedRoot);
        List<RagSourceDocument> documents = new ArrayList<>();
        List<RagSourceExclusion> exclusions = new ArrayList<>();
        List<RagSourceCoverageFailure> failures = new ArrayList<>();
        List<RagSnapshotIssue> issues = new ArrayList<>();
        int occurrenceCount = 0;

        for (Path workspaceDirectory : listWorkspaceDirectories(root, issues)) {
            WorkspaceDiscovery discovery = discoverWorkspace(
                    workspaceDirectory,
                    root.relativize(workspaceDirectory).toString()
            );
            occurrenceCount += discovery.candidateDirectories().size();
            if (occurrenceCount > MAX_DOCUMENT_OCCURRENCES) {
                throw new BusinessException(ErrorCode.RAG_SNAPSHOT_LIMIT_EXCEEDED,
                        "Snapshot contains more than "
                        + MAX_DOCUMENT_OCCURRENCES + " document occurrences");
            }
            issues.addAll(discovery.issues());
            WorkspaceReports reports = readReports(discovery, workspaceDirectory);
            issues.addAll(reports.issues());
            exclusions.addAll(reports.exclusions());
            failures.addAll(reports.failures());
            documents.addAll(readDocuments(discovery, workspaceDirectory, reports.workspaceName(), issues));
        }

        documents.sort(Comparator.comparing(RagSourceDocument::workspaceKey)
                .thenComparing(RagSourceDocument::relativePath)
                .thenComparing(RagSourceDocument::dentryUuid));
        exclusions.sort(Comparator.comparing(RagSourceExclusion::workspaceKey)
                .thenComparing(RagSourceExclusion::relativePath,
                        Comparator.nullsFirst(String::compareTo))
                .thenComparing(RagSourceExclusion::dentryUuid,
                        Comparator.nullsFirst(String::compareTo)));
        failures.sort(Comparator.comparing(RagSourceCoverageFailure::workspaceKey)
                .thenComparing(RagSourceCoverageFailure::relativePath, Comparator.nullsFirst(String::compareTo))
                .thenComparing(RagSourceCoverageFailure::dentryUuid, Comparator.nullsFirst(String::compareTo)));
        issues.sort(Comparator.comparing(RagSnapshotIssue::workspaceKey)
                .thenComparing(RagSnapshotIssue::relativePath)
                .thenComparing(issue -> issue.code().name())
                .thenComparing(RagSnapshotIssue::message));
        return new RagSnapshotScanResult(documents, exclusions, failures, issues);
    }

    private Path validateRoot(Path exportedRoot) {
        if (exportedRoot == null) {
            throw new BusinessException(ErrorCode.RAG_SNAPSHOT_ROOT_INVALID,
                    "Exported root must not be null");
        }
        Path root = exportedRoot.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(root)) {
            throw new BusinessException(ErrorCode.RAG_SNAPSHOT_ROOT_INVALID,
                    "Exported root must not be a symbolic link: " + root);
        }
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            throw new BusinessException(ErrorCode.RAG_SNAPSHOT_ROOT_INVALID,
                    "Exported root is not a readable directory: " + root);
        }
        if (!Files.isReadable(root)) {
            throw new BusinessException(ErrorCode.RAG_SNAPSHOT_ROOT_INVALID,
                    "Exported root is not readable: " + root);
        }
        return root;
    }

    private List<Path> listWorkspaceDirectories(Path root, List<RagSnapshotIssue> issues) {
        try (var entries = Files.list(root)) {
            List<Path> workspaces = new ArrayList<>();
            for (Path entry : entries.sorted(Comparator.comparing(path -> path.getFileName().toString())).toList()) {
                if (Files.isSymbolicLink(entry)) {
                    issues.add(issue(RagSnapshotIssueCode.SYMBOLIC_LINK_SKIPPED,
                            entry.getFileName().toString(), "", "Workspace symbolic link was skipped"));
                } else if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
                    workspaces.add(entry);
                }
            }
            return workspaces;
        } catch (IOException exception) {
            throw new BusinessException(ErrorCode.RAG_SNAPSHOT_SCAN_FAILED,
                    "Failed to list exported root: " + root + ": " + safeMessage(exception));
        }
    }

    private WorkspaceDiscovery discoverWorkspace(Path workspaceDirectory, String workspaceKey) {
        List<Path> candidateDirectories = new ArrayList<>();
        List<Path> reportFiles = new ArrayList<>();
        List<RagSnapshotIssue> issues = new ArrayList<>();
        try {
            Files.walkFileTree(workspaceDirectory, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
                    if (!directory.equals(workspaceDirectory)
                            && SKIPPED_CONTENT_DIRECTORIES.contains(directory.getFileName().toString())) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    Path readme = directory.resolve(README_FILE);
                    Path manifest = directory.resolve(MANIFEST_FILE);
                    if (Files.exists(readme, LinkOption.NOFOLLOW_LINKS)
                            || Files.exists(manifest, LinkOption.NOFOLLOW_LINKS)) {
                        candidateDirectories.add(directory);
                        if (candidateDirectories.size() > MAX_DOCUMENT_OCCURRENCES) {
                            throw new DocumentLimitExceededException();
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    String relativePath = relativePath(workspaceDirectory, file);
                    if (attributes.isSymbolicLink()) {
                        issues.add(issue(RagSnapshotIssueCode.SYMBOLIC_LINK_SKIPPED,
                                workspaceKey, relativePath, "Symbolic link was skipped"));
                    } else if (file.getFileName().toString().equals(EXPORT_REPORT_FILE)) {
                        reportFiles.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exception) throws IOException {
                    if (file.equals(workspaceDirectory)) {
                        throw exception;
                    }
                    issues.add(issue(RagSnapshotIssueCode.DOCUMENT_READ_FAILED,
                            workspaceKey,
                            relativePath(workspaceDirectory, file),
                            "Unreadable snapshot entry was skipped: " + safeMessage(exception)));
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (DocumentLimitExceededException exception) {
            throw new BusinessException(ErrorCode.RAG_SNAPSHOT_LIMIT_EXCEEDED,
                    "Workspace " + workspaceKey + " contains more than "
                    + MAX_DOCUMENT_OCCURRENCES + " document occurrences");
        } catch (IOException exception) {
            throw new BusinessException(ErrorCode.RAG_SNAPSHOT_SCAN_FAILED,
                    "Failed to traverse workspace: " + workspaceDirectory + ": " + safeMessage(exception));
        }
        candidateDirectories.sort(Comparator.comparingInt(Path::getNameCount)
                .thenComparing(path -> relativePath(workspaceDirectory, path)));
        reportFiles.sort(Comparator.comparing(path -> relativePath(workspaceDirectory, path)));
        return new WorkspaceDiscovery(workspaceKey, candidateDirectories, reportFiles, issues);
    }

    private WorkspaceReports readReports(WorkspaceDiscovery discovery, Path workspaceDirectory) {
        String workspaceName = discovery.workspaceKey();
        List<RagSourceExclusion> exclusions = new ArrayList<>();
        List<RagSourceCoverageFailure> failures = new ArrayList<>();
        List<RagSnapshotIssue> issues = new ArrayList<>();
        boolean workspaceNameFromRootReport = false;
        for (Path reportFile : discovery.reportFiles()) {
            String relativeReportPath = relativePath(workspaceDirectory, reportFile);
            try {
                JsonNode report = objectMapper.readTree(reportFile.toFile());
                if (report == null || !report.isObject()) {
                    throw new IOException("Report root must be a JSON object");
                }
                String reportWorkspaceName = textOrNull(report.path("workspaceName"));
                boolean rootReport = reportFile.getParent().equals(workspaceDirectory);
                if (reportWorkspaceName != null && (rootReport || !workspaceNameFromRootReport)) {
                    workspaceName = reportWorkspaceName;
                    workspaceNameFromRootReport = rootReport;
                }
                JsonNode excludedDocuments = report.path("excludedDocuments");
                if (!excludedDocuments.isMissingNode() && !excludedDocuments.isArray()) {
                    throw new IOException("excludedDocuments must be an array");
                }
                List<RagSourceExclusion> reportExclusions = new ArrayList<>();
                for (JsonNode exclusion : excludedDocuments) {
                    if (!exclusion.isObject()) {
                        throw new IOException("excludedDocuments entries must be JSON objects");
                    }
                    reportExclusions.add(new RagSourceExclusion(
                            discovery.workspaceKey(),
                            reportWorkspaceName == null ? workspaceName : reportWorkspaceName,
                            textOrNull(exclusion.path("dentryUuid")),
                            textOrNull(exclusion.path("docName")),
                            readSourcePath(exclusion.path("sourcePath"), "excludedDocuments"),
                            textOrNull(exclusion.path("reasonCode")),
                            textOrNull(exclusion.path("extension"))
                    ));
                }

                JsonNode failedDocuments = report.path("failedDocuments");
                if (!failedDocuments.isMissingNode() && !failedDocuments.isArray()) {
                    throw new IOException("failedDocuments must be an array");
                }
                List<RagSourceCoverageFailure> reportFailures = new ArrayList<>();
                for (JsonNode failure : failedDocuments) {
                    if (!failure.isObject()) {
                        throw new IOException("failedDocuments entries must be JSON objects");
                    }
                    reportFailures.add(new RagSourceCoverageFailure(
                            discovery.workspaceKey(),
                            reportWorkspaceName == null ? workspaceName : reportWorkspaceName,
                            textOrNull(failure.path("dentryUuid")),
                            textOrNull(failure.path("docName")),
                            readSourcePath(failure.path("sourcePath"), "failedDocuments"),
                            textOrNull(failure.path("errorCode"))
                    ));
                }
                exclusions.addAll(reportExclusions);
                failures.addAll(reportFailures);
            } catch (IOException | RuntimeException exception) {
                issues.add(issue(RagSnapshotIssueCode.INVALID_EXPORT_REPORT, discovery.workspaceKey(),
                        relativeReportPath, "Failed to read export report: " + safeMessage(exception)));
            }
        }
        return new WorkspaceReports(workspaceName, exclusions, failures, issues);
    }

    private List<RagSourceDocument> readDocuments(WorkspaceDiscovery discovery,
                                                   Path workspaceDirectory,
                                                   String workspaceName,
                                                   List<RagSnapshotIssue> issues) {
        List<RagSourceDocument> documents = new ArrayList<>();
        Map<Path, Path> structuralParents = structuralParents(discovery.candidateDirectories());
        Map<Path, ParsedManifest> parsedManifests = new HashMap<>();
        Map<Path, Integer> referenceDepths = new HashMap<>();

        for (Path documentDirectory : discovery.candidateDirectories()) {
            String relativeDocumentPath = relativePath(workspaceDirectory, documentDirectory);
            Path readme = documentDirectory.resolve(README_FILE);
            Path manifestFile = documentDirectory.resolve(MANIFEST_FILE);
            if (!isPhysicalRegularFile(readme) || !isPhysicalRegularFile(manifestFile)) {
                issues.add(issue(RagSnapshotIssueCode.INCOMPLETE_DOCUMENT, discovery.workspaceKey(),
                        relativeDocumentPath, "Document directory must contain physical README.md and manifest.json files"));
                continue;
            }

            try {
                long markdownSize = Files.size(readme);
                if (markdownSize > MAX_MARKDOWN_BYTES) {
                    issues.add(issue(RagSnapshotIssueCode.DOCUMENT_TOO_LARGE, discovery.workspaceKey(),
                            relativeDocumentPath, "README.md exceeds " + MAX_MARKDOWN_BYTES + " bytes"));
                    continue;
                }
                ParsedManifest manifest = readManifest(manifestFile);
                byte[] markdownBytes = Files.readAllBytes(readme);
                String markdown = decodeUtf8(markdownBytes);
                Path structuralParent = structuralParents.get(documentDirectory);
                boolean reference = structuralParent != null;
                ParsedManifest parentManifest = structuralParent == null ? null : parsedManifests.get(structuralParent);
                int referenceDepth = reference
                        ? referenceDepths.getOrDefault(structuralParent, 0) + 1
                        : 0;
                if (reference && parentManifest == null) {
                    issues.add(issue(RagSnapshotIssueCode.PARENT_DOCUMENT_UNAVAILABLE, discovery.workspaceKey(),
                            relativeDocumentPath, "Reference parent document was not readable"));
                }
                RagSourceDocument document = new RagSourceDocument(
                        discovery.workspaceKey(),
                        workspaceName,
                        manifest.dentryUuid(),
                        manifest.docName(),
                        relativeDocumentPath,
                        markdown,
                        sha256(markdownBytes),
                        reference,
                        parentManifest == null ? null : parentManifest.dentryUuid(),
                        referenceDepth,
                        manifest.warnings(),
                        documentDirectory
                );
                documents.add(document);
                parsedManifests.put(documentDirectory, manifest);
                referenceDepths.put(documentDirectory, referenceDepth);
            } catch (InvalidManifestException exception) {
                issues.add(issue(RagSnapshotIssueCode.INVALID_MANIFEST, discovery.workspaceKey(),
                        relativeDocumentPath, exception.getMessage()));
            } catch (IOException exception) {
                issues.add(issue(RagSnapshotIssueCode.DOCUMENT_READ_FAILED, discovery.workspaceKey(),
                        relativeDocumentPath, "Failed to read document: " + safeMessage(exception)));
            }
        }
        return documents;
    }

    private Map<Path, Path> structuralParents(List<Path> candidates) {
        Set<Path> candidateSet = Set.copyOf(candidates);
        Map<Path, Path> parents = new HashMap<>();
        for (Path candidate : candidates) {
            Path ancestor = candidate.getParent();
            while (ancestor != null) {
                if (candidateSet.contains(ancestor)) {
                    Path between = ancestor.relativize(candidate);
                    if (between.getNameCount() > 1 && between.getName(0).toString().equals("references")) {
                        parents.put(candidate, ancestor);
                    }
                    break;
                }
                ancestor = ancestor.getParent();
            }
        }
        return parents;
    }

    private ParsedManifest readManifest(Path manifestFile) throws IOException, InvalidManifestException {
        JsonNode manifest;
        try {
            manifest = objectMapper.readTree(manifestFile.toFile());
        } catch (JsonProcessingException exception) {
            throw new InvalidManifestException("Manifest is not valid JSON: " + safeMessage(exception));
        }
        if (manifest == null || !manifest.isObject()) {
            throw new InvalidManifestException("Manifest root must be a JSON object");
        }
        String dentryUuid = requiredText(manifest, "dentryUuid");
        String docName = requiredText(manifest, "docName");
        List<String> warnings = new ArrayList<>();
        JsonNode warningNode = manifest.path("warnings");
        if (!warningNode.isMissingNode() && !warningNode.isArray()) {
            throw new InvalidManifestException("Manifest warnings must be an array");
        }
        for (JsonNode warning : warningNode) {
            if (!warning.isTextual()) {
                throw new InvalidManifestException("Manifest warnings must contain only strings");
            }
            warnings.add(warning.asText());
        }
        return new ParsedManifest(dentryUuid, docName, warnings);
    }

    private String requiredText(JsonNode object, String field) throws InvalidManifestException {
        String value = textOrNull(object.path(field));
        if (value == null) {
            throw new InvalidManifestException("Manifest " + field + " must be a non-blank string");
        }
        return value;
    }

    private String readSourcePath(JsonNode sourcePath, String reportField) throws IOException {
        if (sourcePath.isMissingNode() || sourcePath.isNull()) {
            return null;
        }
        if (!sourcePath.isArray()) {
            throw new IOException(reportField + ".sourcePath must be an array");
        }
        List<String> segments = new ArrayList<>();
        for (JsonNode segment : sourcePath) {
            if (!segment.isTextual() || segment.asText().isBlank()) {
                throw new IOException(
                        reportField + ".sourcePath must contain non-blank strings");
            }
            segments.add(segment.asText());
        }
        return String.join("/", segments);
    }

    private String decodeUtf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
    }

    private String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private boolean isPhysicalRegularFile(Path path) {
        return !Files.isSymbolicLink(path) && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
    }

    private String textOrNull(JsonNode node) {
        if (!node.isTextual() || node.asText().isBlank()) {
            return null;
        }
        return node.asText();
    }

    private static String relativePath(Path root, Path path) {
        String value = root.relativize(path).toString().replace('\\', '/');
        return value.equals(".") ? "" : value;
    }

    private RagSnapshotIssue issue(RagSnapshotIssueCode code,
                                   String workspaceKey,
                                   String relativePath,
                                   String message) {
        return new RagSnapshotIssue(code, workspaceKey, relativePath, message);
    }

    private String safeMessage(Exception exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }

    private record WorkspaceDiscovery(
            String workspaceKey,
            List<Path> candidateDirectories,
            List<Path> reportFiles,
            List<RagSnapshotIssue> issues
    ) {
    }

    private record WorkspaceReports(
            String workspaceName,
            List<RagSourceExclusion> exclusions,
            List<RagSourceCoverageFailure> failures,
            List<RagSnapshotIssue> issues
    ) {
    }

    private record ParsedManifest(String dentryUuid, String docName, List<String> warnings) {
        private ParsedManifest {
            warnings = List.copyOf(warnings);
        }
    }

    private static final class InvalidManifestException extends Exception {
        private InvalidManifestException(String message) {
            super(message);
        }
    }

    private static final class DocumentLimitExceededException extends RuntimeException {
    }
}

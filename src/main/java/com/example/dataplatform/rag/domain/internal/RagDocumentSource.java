package com.example.dataplatform.rag.domain.internal;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

public record RagDocumentSource(
        String workspaceKey,
        String workspaceName,
        String dentryUuid,
        String docName,
        String relativePath,
        boolean reference,
        String parentDentryUuid,
        int referenceDepth,
        List<String> sourceWarnings,
        Path sourceDirectory,
        String originalContentHash
) {
    public RagDocumentSource {
        Objects.requireNonNull(workspaceKey, "workspaceKey must not be null");
        Objects.requireNonNull(workspaceName, "workspaceName must not be null");
        Objects.requireNonNull(dentryUuid, "dentryUuid must not be null");
        Objects.requireNonNull(docName, "docName must not be null");
        Objects.requireNonNull(relativePath, "relativePath must not be null");
        sourceWarnings = sourceWarnings == null ? List.of() : List.copyOf(sourceWarnings);
        sourceDirectory = Objects.requireNonNull(sourceDirectory, "sourceDirectory must not be null")
                .toAbsolutePath().normalize();
        Objects.requireNonNull(originalContentHash, "originalContentHash must not be null");
        if (referenceDepth < 0) {
            throw new IllegalArgumentException("referenceDepth must not be negative");
        }
        if (!reference && (parentDentryUuid != null || referenceDepth != 0)) {
            throw new IllegalArgumentException("Non-reference source cannot have a parent or reference depth");
        }
    }
}

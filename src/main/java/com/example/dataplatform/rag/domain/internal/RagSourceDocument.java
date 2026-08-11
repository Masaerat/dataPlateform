package com.example.dataplatform.rag.domain.internal;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

public record RagSourceDocument(
        String workspaceKey,
        String workspaceName,
        String dentryUuid,
        String docName,
        String relativePath,
        String markdown,
        String contentHash,
        boolean reference,
        String parentDentryUuid,
        int referenceDepth,
        List<String> sourceWarnings,
        Path sourceDirectory
) {
    public RagSourceDocument {
        Objects.requireNonNull(workspaceKey, "workspaceKey must not be null");
        Objects.requireNonNull(workspaceName, "workspaceName must not be null");
        Objects.requireNonNull(dentryUuid, "dentryUuid must not be null");
        Objects.requireNonNull(docName, "docName must not be null");
        Objects.requireNonNull(relativePath, "relativePath must not be null");
        Objects.requireNonNull(markdown, "markdown must not be null");
        Objects.requireNonNull(contentHash, "contentHash must not be null");
        sourceWarnings = sourceWarnings == null ? List.of() : List.copyOf(sourceWarnings);
        sourceDirectory = Objects.requireNonNull(sourceDirectory, "sourceDirectory must not be null")
                .toAbsolutePath().normalize();
        if (referenceDepth < 0) {
            throw new IllegalArgumentException("referenceDepth must not be negative");
        }
        if (!reference && (parentDentryUuid != null || referenceDepth != 0)) {
            throw new IllegalArgumentException("Non-reference document cannot have a parent or reference depth");
        }
    }
}

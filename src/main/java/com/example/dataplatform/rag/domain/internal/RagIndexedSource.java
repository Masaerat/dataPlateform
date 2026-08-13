package com.example.dataplatform.rag.domain.internal;

import java.util.List;
import java.util.Objects;

public record RagIndexedSource(
        String workspaceKey,
        String workspaceName,
        String dentryUuid,
        String docName,
        String relativePath,
        boolean reference,
        String parentDentryUuid,
        int referenceDepth,
        List<String> sourceWarnings,
        String sourceDirectory,
        String originalContentHash
) {
    public RagIndexedSource {
        Objects.requireNonNull(workspaceKey, "workspaceKey must not be null");
        Objects.requireNonNull(workspaceName, "workspaceName must not be null");
        Objects.requireNonNull(dentryUuid, "dentryUuid must not be null");
        Objects.requireNonNull(docName, "docName must not be null");
        Objects.requireNonNull(relativePath, "relativePath must not be null");
        sourceWarnings = sourceWarnings == null ? List.of() : List.copyOf(sourceWarnings);
        Objects.requireNonNull(sourceDirectory, "sourceDirectory must not be null");
        Objects.requireNonNull(originalContentHash, "originalContentHash must not be null");
        if (referenceDepth < 0) {
            throw new IllegalArgumentException("referenceDepth must not be negative");
        }
    }

    public static RagIndexedSource from(RagDocumentSource source) {
        Objects.requireNonNull(source, "source must not be null");
        return new RagIndexedSource(
                source.workspaceKey(), source.workspaceName(), source.dentryUuid(), source.docName(),
                source.relativePath(), source.reference(), source.parentDentryUuid(),
                source.referenceDepth(), source.sourceWarnings(), source.sourceDirectory().toString(),
                source.originalContentHash()
        );
    }
}

package com.example.dataplatform.rag.domain.internal;

public record RagSourceExclusion(
        String workspaceKey,
        String workspaceName,
        String dentryUuid,
        String docName,
        String relativePath,
        String reasonCode,
        String extension
) {
}

package com.example.dataplatform.rag.domain.internal;

public record RagSourceCoverageFailure(
        String workspaceKey,
        String workspaceName,
        String dentryUuid,
        String docName,
        String relativePath,
        String errorCode
) {
}

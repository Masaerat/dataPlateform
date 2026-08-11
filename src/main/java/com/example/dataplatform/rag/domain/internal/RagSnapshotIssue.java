package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagSnapshotIssueCode;

import java.util.Objects;

public record RagSnapshotIssue(
        RagSnapshotIssueCode code,
        String workspaceKey,
        String relativePath,
        String message
) {
    public RagSnapshotIssue {
        Objects.requireNonNull(code, "code must not be null");
        workspaceKey = workspaceKey == null ? "" : workspaceKey;
        relativePath = relativePath == null ? "" : relativePath;
        message = message == null ? "" : message;
    }
}

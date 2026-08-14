package com.example.dataplatform.rag.domain.internal;

public record RagEvaluationTarget(
        String workspaceKey,
        String dentryUuid,
        String chunkId
) {
    public RagEvaluationTarget {
        workspaceKey = requireText(workspaceKey, "workspaceKey");
        dentryUuid = requireText(dentryUuid, "dentryUuid");
        chunkId = normalizeOptionalText(chunkId, "chunkId");
    }

    private static String requireText(String value, String name) {
        String normalized = value == null ? null : value.trim();
        if (normalized == null || normalized.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return normalized;
    }

    private static String normalizeOptionalText(String value, String name) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException(name + " must be null or non-blank");
        }
        return normalized;
    }
}

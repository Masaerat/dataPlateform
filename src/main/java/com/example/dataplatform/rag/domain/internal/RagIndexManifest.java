package com.example.dataplatform.rag.domain.internal;

import java.util.Objects;

public record RagIndexManifest(
        int schemaVersion,
        String versionId,
        String createdAt,
        RagEmbeddingModel model,
        int chunkCount,
        int vectorCount,
        int canonicalDocumentCount,
        int sourceCount,
        long promptTokenCount
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;

    public RagIndexManifest {
        if (schemaVersion != CURRENT_SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported index schema version");
        }
        if (versionId == null || versionId.isBlank()) {
            throw new IllegalArgumentException("versionId must not be blank");
        }
        if (createdAt == null || createdAt.isBlank()) {
            throw new IllegalArgumentException("createdAt must not be blank");
        }
        Objects.requireNonNull(model, "model must not be null");
        if (chunkCount <= 0 || vectorCount != chunkCount || canonicalDocumentCount <= 0
                || sourceCount < canonicalDocumentCount || promptTokenCount < 0) {
            throw new IllegalArgumentException("Index manifest statistics are invalid");
        }
    }
}

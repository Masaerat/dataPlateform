package com.example.dataplatform.rag.domain.internal;

import java.nio.file.Path;
import java.util.Objects;

public record RagRetrievalIndexSnapshot(
        Path indexDirectory,
        RagIndexManifest manifest
) {
    public RagRetrievalIndexSnapshot {
        Objects.requireNonNull(indexDirectory, "indexDirectory must not be null");
        Objects.requireNonNull(manifest, "manifest must not be null");
        indexDirectory = indexDirectory.toAbsolutePath().normalize();
        Path fileName = indexDirectory.getFileName();
        if (fileName == null || !fileName.toString().equals(manifest.versionId())) {
            throw new IllegalArgumentException(
                    "Index directory must match the manifest version");
        }
    }
}

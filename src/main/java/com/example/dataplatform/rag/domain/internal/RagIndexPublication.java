package com.example.dataplatform.rag.domain.internal;

import java.nio.file.Path;
import java.util.Objects;

public record RagIndexPublication(
        RagIndexManifest manifest,
        Path indexDirectory,
        Path currentPointer
) {
    public RagIndexPublication {
        Objects.requireNonNull(manifest, "manifest must not be null");
        indexDirectory = Objects.requireNonNull(indexDirectory, "indexDirectory must not be null")
                .toAbsolutePath().normalize();
        currentPointer = Objects.requireNonNull(currentPointer, "currentPointer must not be null")
                .toAbsolutePath().normalize();
    }
}

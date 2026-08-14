package com.example.dataplatform.rag.domain.internal;

import java.nio.file.Path;
import java.util.Objects;

public record RagIndexBuildReport(
        Path exportedRoot,
        int sourceDocuments,
        int sourceExclusions,
        int sourceCoverageFailures,
        int snapshotIssues,
        int canonicalDocuments,
        int duplicateOccurrences,
        int sections,
        int blocks,
        int chunks,
        int oversizedBlocks,
        int splitFailures,
        int embeddings,
        int attemptedEmbeddingBatches,
        int successfulEmbeddingBatches,
        long promptTokenCount,
        RagEmbeddingModel model,
        RagIndexPublication publication,
        RagIndexBuildTimings timings
) {
    public RagIndexBuildReport {
        exportedRoot = Objects.requireNonNull(exportedRoot, "exportedRoot must not be null")
                .toAbsolutePath().normalize();
        Objects.requireNonNull(model, "model must not be null");
        Objects.requireNonNull(publication, "publication must not be null");
        Objects.requireNonNull(timings, "timings must not be null");
        if (sourceDocuments <= 0 || canonicalDocuments <= 0 || sections <= 0
                || blocks <= 0 || chunks <= 0 || embeddings <= 0
                || sourceExclusions < 0 || sourceCoverageFailures < 0 || snapshotIssues < 0
                || duplicateOccurrences < 0 || oversizedBlocks < 0 || splitFailures < 0
                || attemptedEmbeddingBatches <= 0 || successfulEmbeddingBatches <= 0
                || promptTokenCount < 0) {
            throw new IllegalArgumentException("Index build report counts are invalid");
        }
        if (sourceDocuments != canonicalDocuments + duplicateOccurrences) {
            throw new IllegalArgumentException(
                    "Source documents must equal canonical documents plus duplicates");
        }
        if (sourceCoverageFailures != 0 || snapshotIssues != 0
                || oversizedBlocks != 0 || splitFailures != 0) {
            throw new IllegalArgumentException("A successful index build cannot contain diagnostics");
        }
        if (embeddings != chunks || attemptedEmbeddingBatches != successfulEmbeddingBatches) {
            throw new IllegalArgumentException("Every chunk must have one successful embedding");
        }
        RagIndexManifest manifest = publication.manifest();
        if (!model.equals(manifest.model())
                || manifest.chunkCount() != chunks
                || manifest.vectorCount() != embeddings
                || manifest.canonicalDocumentCount() != canonicalDocuments
                || manifest.sourceCount() != sourceDocuments
                || manifest.promptTokenCount() != promptTokenCount) {
            throw new IllegalArgumentException("Published manifest does not match the build report");
        }
    }
}

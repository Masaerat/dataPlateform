package com.example.dataplatform.rag.domain.internal;

import java.util.List;

public record RagSnapshotScanResult(
        List<RagSourceDocument> documents,
        List<RagSourceExclusion> sourceExclusions,
        List<RagSourceCoverageFailure> coverageFailures,
        List<RagSnapshotIssue> issues
) {
    public RagSnapshotScanResult {
        documents = documents == null ? List.of() : List.copyOf(documents);
        sourceExclusions = sourceExclusions == null ? List.of() : List.copyOf(sourceExclusions);
        coverageFailures = coverageFailures == null ? List.of() : List.copyOf(coverageFailures);
        issues = issues == null ? List.of() : List.copyOf(issues);
    }
}

package com.example.dataplatform.rag.domain.internal;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

public record RagIndexBuildTimings(
        Duration snapshotScan,
        Duration canonicalization,
        Duration segmentation,
        Duration chunking,
        Duration embedding,
        Duration publication,
        Duration total
) {
    public RagIndexBuildTimings {
        List<Duration> stages = List.of(
                Objects.requireNonNull(snapshotScan, "snapshotScan must not be null"),
                Objects.requireNonNull(canonicalization, "canonicalization must not be null"),
                Objects.requireNonNull(segmentation, "segmentation must not be null"),
                Objects.requireNonNull(chunking, "chunking must not be null"),
                Objects.requireNonNull(embedding, "embedding must not be null"),
                Objects.requireNonNull(publication, "publication must not be null")
        );
        Objects.requireNonNull(total, "total must not be null");
        if (stages.stream().anyMatch(Duration::isNegative) || total.isNegative()) {
            throw new IllegalArgumentException("Index build durations must not be negative");
        }
        Duration measuredStages = stages.stream().reduce(Duration.ZERO, Duration::plus);
        if (total.compareTo(measuredStages) < 0) {
            throw new IllegalArgumentException("Total duration must cover all measured stages");
        }
    }
}

package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagRetrievalRoute;

import java.util.List;
import java.util.Objects;

public record RagEvaluationRouteSummary(
        RagRetrievalRoute route,
        List<RagEvaluationMetricAtK> metrics
) {
    public RagEvaluationRouteSummary {
        Objects.requireNonNull(route, "route must not be null");
        metrics = metrics == null ? List.of() : List.copyOf(metrics);
        if (metrics.isEmpty() || metrics.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Route metrics must not be empty or contain null");
        }
        int previous = 0;
        for (RagEvaluationMetricAtK metric : metrics) {
            if (metric.cutoff() <= previous) {
                throw new IllegalArgumentException("Route metric cutoffs must be increasing");
            }
            previous = metric.cutoff();
        }
    }
}

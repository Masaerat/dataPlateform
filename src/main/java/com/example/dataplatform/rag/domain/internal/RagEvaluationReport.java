package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagRetrievalRoute;

import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;

public record RagEvaluationReport(
        String indexVersionId,
        RagEvaluationOptions options,
        List<RagEvaluationCaseResult> caseResults,
        List<RagEvaluationRouteSummary> routeSummaries,
        Duration duration
) {
    public RagEvaluationReport {
        if (indexVersionId == null || indexVersionId.isBlank()) {
            throw new IllegalArgumentException("indexVersionId must not be blank");
        }
        Objects.requireNonNull(options, "options must not be null");
        caseResults = caseResults == null ? List.of() : List.copyOf(caseResults);
        routeSummaries = routeSummaries == null ? List.of() : List.copyOf(routeSummaries);
        Objects.requireNonNull(duration, "duration must not be null");
        if (caseResults.isEmpty() || duration.isNegative()
                || caseResults.stream().anyMatch(Objects::isNull)
                || routeSummaries.stream().anyMatch(Objects::isNull)
                || routeSummaries.size() != RagRetrievalRoute.values().length
                || caseResults.stream().anyMatch(result ->
                !indexVersionId.equals(result.indexVersionId()))) {
            throw new IllegalArgumentException("Evaluation report is invalid");
        }
        EnumSet<RagRetrievalRoute> routes = EnumSet.noneOf(RagRetrievalRoute.class);
        for (RagEvaluationRouteSummary summary : routeSummaries) {
            if (!routes.add(summary.route())
                    || summary.metrics().size() != options.cutoffs().size()) {
                throw new IllegalArgumentException(
                        "Report must contain one complete summary for every route");
            }
            for (int index = 0; index < summary.metrics().size(); index++) {
                RagEvaluationMetricAtK metric = summary.metrics().get(index);
                if (metric.cutoff() != options.cutoffs().get(index)
                        || metric.caseCount() != caseResults.size()) {
                    throw new IllegalArgumentException(
                            "Report metrics must match its options and case count");
                }
            }
        }
    }
}

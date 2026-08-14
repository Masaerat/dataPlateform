package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.rag.domain.enums.RagRetrievalRoute;

import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;

public record RagEvaluationCaseResult(
        RagEvaluationCase evaluationCase,
        String indexVersionId,
        List<RagEvaluationRouteCaseResult> routeResults,
        Duration duration
) {
    public RagEvaluationCaseResult {
        Objects.requireNonNull(evaluationCase, "evaluationCase must not be null");
        if (indexVersionId == null || indexVersionId.isBlank()) {
            throw new IllegalArgumentException("indexVersionId must not be blank");
        }
        routeResults = routeResults == null ? List.of() : List.copyOf(routeResults);
        Objects.requireNonNull(duration, "duration must not be null");
        if (duration.isNegative() || routeResults.stream().anyMatch(Objects::isNull)
                || routeResults.size() != RagRetrievalRoute.values().length) {
            throw new IllegalArgumentException("Case evaluation result is invalid");
        }
        EnumSet<RagRetrievalRoute> routes = EnumSet.noneOf(RagRetrievalRoute.class);
        for (RagEvaluationRouteCaseResult routeResult : routeResults) {
            if (!routes.add(routeResult.route())
                    || routeResult.targetMatches().size()
                    != evaluationCase.expectedTargets().size()) {
                throw new IllegalArgumentException(
                        "Case result must contain each route and every target exactly once");
            }
            for (int index = 0; index < routeResult.targetMatches().size(); index++) {
                if (!routeResult.targetMatches().get(index).target()
                        .equals(evaluationCase.expectedTargets().get(index))) {
                    throw new IllegalArgumentException(
                            "Route target matches must follow the evaluation target order");
                }
            }
        }
    }
}

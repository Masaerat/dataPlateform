package com.example.dataplatform.rag.evaluation;

import com.example.dataplatform.rag.domain.enums.RagRetrievalRoute;
import com.example.dataplatform.rag.domain.internal.RagEvaluationCase;
import com.example.dataplatform.rag.domain.internal.RagEvaluationCaseResult;
import com.example.dataplatform.rag.domain.internal.RagEvaluationMetricAtK;
import com.example.dataplatform.rag.domain.internal.RagEvaluationRouteCaseResult;
import com.example.dataplatform.rag.domain.internal.RagEvaluationRouteSummary;
import com.example.dataplatform.rag.domain.internal.RagEvaluationTarget;
import com.example.dataplatform.rag.domain.internal.RagEvaluationTargetMatch;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class RagEvaluationMetricsCalculatorTests {
    private final RagEvaluationMetricsCalculator calculator =
            new RagEvaluationMetricsCalculator();

    @Test
    void calculatesMacroHitRateRecallAndMrrAtEveryCutoff() {
        RagEvaluationCaseResult first = caseResult(
                evaluationCase("first", target("a"), target("b")),
                List.of("chunk-a", "noise", "chunk-b"),
                List.of(match(target("a"), 1, "chunk-a"),
                        match(target("b"), 3, "chunk-b")));
        RagEvaluationCaseResult second = caseResult(
                evaluationCase("second", target("c")),
                List.of("noise", "chunk-c"),
                List.of(match(target("c"), 2, "chunk-c")));
        RagEvaluationCaseResult third = caseResult(
                evaluationCase("third", target("d")),
                List.of("noise"),
                List.of(match(target("d"), null, null)));

        List<RagEvaluationRouteSummary> summaries = calculator.summarize(
                List.of(first, second, third), List.of(1, 3));

        assertThat(summaries).extracting(RagEvaluationRouteSummary::route)
                .containsExactly(RagRetrievalRoute.BM25,
                        RagRetrievalRoute.VECTOR, RagRetrievalRoute.HYBRID);
        RagEvaluationMetricAtK atOne = summaries.getFirst().metrics().getFirst();
        assertThat(atOne.caseCount()).isEqualTo(3);
        assertThat(atOne.hitRate()).isCloseTo(1.0d / 3.0d, within(0.000_001d));
        assertThat(atOne.recall()).isCloseTo(1.0d / 6.0d, within(0.000_001d));
        assertThat(atOne.meanReciprocalRank())
                .isCloseTo(1.0d / 3.0d, within(0.000_001d));

        RagEvaluationMetricAtK atThree = summaries.getFirst().metrics().get(1);
        assertThat(atThree.hitRate()).isCloseTo(2.0d / 3.0d, within(0.000_001d));
        assertThat(atThree.recall()).isCloseTo(2.0d / 3.0d, within(0.000_001d));
        assertThat(atThree.meanReciprocalRank()).isCloseTo(0.5d, within(0.000_001d));
    }

    private RagEvaluationCaseResult caseResult(RagEvaluationCase evaluationCase,
                                                List<String> rankedChunkIds,
                                                List<RagEvaluationTargetMatch> matches) {
        List<RagEvaluationRouteCaseResult> routes = new ArrayList<>();
        for (RagRetrievalRoute route : RagRetrievalRoute.values()) {
            routes.add(new RagEvaluationRouteCaseResult(route, rankedChunkIds, matches));
        }
        return new RagEvaluationCaseResult(
                evaluationCase, "idx-test", routes, Duration.ZERO);
    }

    private RagEvaluationCase evaluationCase(String caseId,
                                              RagEvaluationTarget... targets) {
        return new RagEvaluationCase(
                caseId, "query " + caseId, List.of("workspace"), List.of(targets));
    }

    private RagEvaluationTarget target(String suffix) {
        return new RagEvaluationTarget("workspace", "doc-" + suffix, "chunk-" + suffix);
    }

    private RagEvaluationTargetMatch match(RagEvaluationTarget target,
                                            Integer rank,
                                            String chunkId) {
        return new RagEvaluationTargetMatch(target, rank, chunkId);
    }
}

package com.example.dataplatform.rag.evaluation;

import com.example.dataplatform.rag.domain.enums.RagRetrievalRoute;
import com.example.dataplatform.rag.domain.internal.RagEvaluationCase;
import com.example.dataplatform.rag.domain.internal.RagEvaluationCaseResult;
import com.example.dataplatform.rag.domain.internal.RagEvaluationMetricAtK;
import com.example.dataplatform.rag.domain.internal.RagEvaluationRouteCaseResult;
import com.example.dataplatform.rag.domain.internal.RagEvaluationRouteSummary;
import com.example.dataplatform.rag.domain.internal.RagEvaluationTarget;
import com.example.dataplatform.rag.domain.internal.RagEvaluationTargetMatch;
import com.example.dataplatform.rag.domain.internal.RagHybridRetrievalTrace;
import com.example.dataplatform.rag.domain.internal.RagHybridSearchHit;
import com.example.dataplatform.rag.domain.internal.RagIndexedSource;
import com.example.dataplatform.rag.domain.internal.RagTextSearchHit;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class RagEvaluationMetricsCalculator {
    public RagEvaluationCaseResult evaluateCase(RagEvaluationCase evaluationCase,
                                                RagHybridRetrievalTrace trace,
                                                int maximumCutoff,
                                                Duration duration) {
        Objects.requireNonNull(evaluationCase, "evaluationCase must not be null");
        Objects.requireNonNull(trace, "trace must not be null");
        Objects.requireNonNull(duration, "duration must not be null");
        if (maximumCutoff <= 0) {
            throw new IllegalArgumentException("maximumCutoff must be greater than zero");
        }
        List<RankedChunk> bm25 = trace.bm25Result().hits().stream()
                .limit(maximumCutoff)
                .map(this::rankedChunk)
                .toList();
        List<RankedChunk> vector = trace.vectorResult().hits().stream()
                .limit(maximumCutoff)
                .map(this::rankedChunk)
                .toList();
        List<RankedChunk> hybrid = trace.hybridResult().hits().stream()
                .limit(maximumCutoff)
                .map(this::rankedChunk)
                .toList();
        return new RagEvaluationCaseResult(
                evaluationCase,
                trace.hybridResult().indexVersionId(),
                List.of(
                        evaluateRoute(RagRetrievalRoute.BM25, evaluationCase, bm25),
                        evaluateRoute(RagRetrievalRoute.VECTOR, evaluationCase, vector),
                        evaluateRoute(RagRetrievalRoute.HYBRID, evaluationCase, hybrid)),
                duration);
    }

    public List<RagEvaluationRouteSummary> summarize(
            List<RagEvaluationCaseResult> caseResults,
            List<Integer> cutoffs) {
        List<RagEvaluationCaseResult> normalizedResults = caseResults == null
                ? List.of() : List.copyOf(caseResults);
        List<Integer> normalizedCutoffs = cutoffs == null
                ? List.of() : List.copyOf(cutoffs);
        if (normalizedResults.isEmpty()
                || normalizedResults.stream().anyMatch(Objects::isNull)
                || normalizedCutoffs.isEmpty()) {
            throw new IllegalArgumentException("Case results and cutoffs must not be empty");
        }
        int previousCutoff = 0;
        for (Integer cutoff : normalizedCutoffs) {
            if (cutoff == null || cutoff <= previousCutoff) {
                throw new IllegalArgumentException(
                        "Cutoffs must be non-null and strictly increasing");
            }
            previousCutoff = cutoff;
        }
        List<RagEvaluationRouteSummary> summaries = new ArrayList<>();
        for (RagRetrievalRoute route : RagRetrievalRoute.values()) {
            List<RagEvaluationMetricAtK> metrics = normalizedCutoffs.stream()
                    .map(cutoff -> summarizeAtK(normalizedResults, route, cutoff))
                    .toList();
            summaries.add(new RagEvaluationRouteSummary(route, metrics));
        }
        return List.copyOf(summaries);
    }

    private RagEvaluationRouteCaseResult evaluateRoute(RagRetrievalRoute route,
                                                        RagEvaluationCase evaluationCase,
                                                        List<RankedChunk> rankedChunks) {
        List<RagEvaluationTargetMatch> targetMatches = evaluationCase.expectedTargets().stream()
                .map(target -> firstMatch(target, rankedChunks))
                .toList();
        return new RagEvaluationRouteCaseResult(
                route,
                rankedChunks.stream().map(RankedChunk::chunkId).toList(),
                targetMatches);
    }

    private RagEvaluationTargetMatch firstMatch(RagEvaluationTarget target,
                                                 List<RankedChunk> rankedChunks) {
        for (RankedChunk chunk : rankedChunks) {
            if (matches(target, chunk)) {
                return new RagEvaluationTargetMatch(target, chunk.rank(), chunk.chunkId());
            }
        }
        return new RagEvaluationTargetMatch(target, null, null);
    }

    private boolean matches(RagEvaluationTarget target, RankedChunk chunk) {
        if (target.chunkId() != null && !target.chunkId().equals(chunk.chunkId())) {
            return false;
        }
        return chunk.sources().stream().anyMatch(source ->
                source.workspaceKey().equals(target.workspaceKey())
                        && source.dentryUuid().equals(target.dentryUuid()));
    }

    private RagEvaluationMetricAtK summarizeAtK(
            List<RagEvaluationCaseResult> caseResults,
            RagRetrievalRoute route,
            int cutoff) {
        double hitCount = 0.0d;
        double recallSum = 0.0d;
        double reciprocalRankSum = 0.0d;
        for (RagEvaluationCaseResult caseResult : caseResults) {
            RagEvaluationRouteCaseResult routeResult = caseResult.routeResults().stream()
                    .filter(result -> result.route() == route)
                    .findFirst()
                    .orElseThrow();
            int matchedTargets = 0;
            int firstRelevantRank = Integer.MAX_VALUE;
            for (RagEvaluationTargetMatch match : routeResult.targetMatches()) {
                if (match.rank() != null && match.rank() <= cutoff) {
                    matchedTargets++;
                    firstRelevantRank = Math.min(firstRelevantRank, match.rank());
                }
            }
            if (matchedTargets > 0) {
                hitCount += 1.0d;
                reciprocalRankSum += 1.0d / firstRelevantRank;
            }
            recallSum += (double) matchedTargets / routeResult.targetMatches().size();
        }
        int caseCount = caseResults.size();
        return new RagEvaluationMetricAtK(
                cutoff,
                caseCount,
                hitCount / caseCount,
                recallSum / caseCount,
                reciprocalRankSum / caseCount);
    }

    private RankedChunk rankedChunk(RagTextSearchHit hit) {
        return new RankedChunk(hit.rank(), hit.chunkId(), hit.sources());
    }

    private RankedChunk rankedChunk(RagHybridSearchHit hit) {
        return new RankedChunk(hit.rank(), hit.chunk().chunkId(), hit.chunk().sources());
    }

    private record RankedChunk(int rank, String chunkId, List<RagIndexedSource> sources) {
        private RankedChunk {
            sources = List.copyOf(sources);
        }
    }
}

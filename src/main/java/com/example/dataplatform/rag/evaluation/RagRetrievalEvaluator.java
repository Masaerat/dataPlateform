package com.example.dataplatform.rag.evaluation;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.domain.internal.RagEvaluationCase;
import com.example.dataplatform.rag.domain.internal.RagEvaluationCaseResult;
import com.example.dataplatform.rag.domain.internal.RagEvaluationOptions;
import com.example.dataplatform.rag.domain.internal.RagEvaluationReport;
import com.example.dataplatform.rag.domain.internal.RagHybridRetrievalTrace;
import com.example.dataplatform.rag.domain.internal.RagTextSearchRequest;
import com.example.dataplatform.rag.retrieval.RagHybridRetriever;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class RagRetrievalEvaluator {
    private final RagHybridRetriever hybridRetriever;
    private final RagEvaluationMetricsCalculator metricsCalculator;

    public RagRetrievalEvaluator(RagHybridRetriever hybridRetriever) {
        this(hybridRetriever, new RagEvaluationMetricsCalculator());
    }

    RagRetrievalEvaluator(RagHybridRetriever hybridRetriever,
                          RagEvaluationMetricsCalculator metricsCalculator) {
        this.hybridRetriever = Objects.requireNonNull(
                hybridRetriever, "hybridRetriever must not be null");
        this.metricsCalculator = Objects.requireNonNull(
                metricsCalculator, "metricsCalculator must not be null");
    }

    public RagEvaluationReport evaluate(List<RagEvaluationCase> evaluationCases) {
        return evaluate(evaluationCases, RagEvaluationOptions.defaults());
    }

    public RagEvaluationReport evaluate(List<RagEvaluationCase> evaluationCases,
                                        RagEvaluationOptions options) {
        List<RagEvaluationCase> cases = validateInput(evaluationCases, options);
        long evaluationStartedAt = System.nanoTime();
        List<RagEvaluationCaseResult> caseResults = new ArrayList<>(cases.size());
        String indexVersionId = null;
        for (RagEvaluationCase evaluationCase : cases) {
            long caseStartedAt = System.nanoTime();
            try {
                RagTextSearchRequest request = new RagTextSearchRequest(
                        evaluationCase.queryText(),
                        evaluationCase.workspaceKeys(),
                        options.maximumCutoff());
                RagHybridRetrievalTrace trace = hybridRetriever.searchWithTrace(
                        request, options.hybridOptions());
                String caseVersionId = trace.hybridResult().indexVersionId();
                if (indexVersionId == null) {
                    indexVersionId = caseVersionId;
                } else if (!indexVersionId.equals(caseVersionId)) {
                    throw evaluationFailure(evaluationCase.caseId(),
                            "Current index changed during evaluation; rerun the complete dataset");
                }
                caseResults.add(metricsCalculator.evaluateCase(
                        evaluationCase,
                        trace,
                        options.maximumCutoff(),
                        Duration.ofNanos(System.nanoTime() - caseStartedAt)));
            } catch (BusinessException exception) {
                if (exception.getErrorCode() == ErrorCode.RAG_EVALUATION_FAILED) {
                    throw exception;
                }
                throw evaluationFailure(evaluationCase.caseId(),
                        exception.getErrorCode() + ": " + safeMessage(exception));
            } catch (RuntimeException exception) {
                throw evaluationFailure(
                        evaluationCase.caseId(), safeMessage(exception));
            }
        }
        return new RagEvaluationReport(
                indexVersionId,
                options,
                caseResults,
                metricsCalculator.summarize(caseResults, options.cutoffs()),
                Duration.ofNanos(System.nanoTime() - evaluationStartedAt));
    }

    private List<RagEvaluationCase> validateInput(List<RagEvaluationCase> evaluationCases,
                                                  RagEvaluationOptions options) {
        if (options == null) {
            throw inputFailure("Evaluation options must not be null");
        }
        if (evaluationCases == null || evaluationCases.isEmpty()
                || evaluationCases.size() > RagEvaluationDatasetReader.MAX_CASES
                || evaluationCases.stream().anyMatch(Objects::isNull)) {
            throw inputFailure("Evaluation cases must contain between 1 and "
                    + RagEvaluationDatasetReader.MAX_CASES + " non-null entries");
        }
        List<RagEvaluationCase> cases = List.copyOf(evaluationCases);
        Set<String> caseIds = new HashSet<>();
        for (RagEvaluationCase evaluationCase : cases) {
            if (!caseIds.add(evaluationCase.caseId())) {
                throw inputFailure("Evaluation case IDs must be unique");
            }
        }
        return cases;
    }

    private String safeMessage(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.isBlank()
                ? throwable.getClass().getSimpleName() : message;
    }

    private BusinessException inputFailure(String message) {
        return new BusinessException(ErrorCode.RAG_EVALUATION_INPUT_INVALID, message);
    }

    private BusinessException evaluationFailure(String caseId, String message) {
        return new BusinessException(ErrorCode.RAG_EVALUATION_FAILED,
                "Evaluation failed for case " + caseId + ": " + message);
    }
}

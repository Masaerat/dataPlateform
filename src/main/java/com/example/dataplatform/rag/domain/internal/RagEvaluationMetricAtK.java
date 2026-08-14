package com.example.dataplatform.rag.domain.internal;

public record RagEvaluationMetricAtK(
        int cutoff,
        int caseCount,
        double hitRate,
        double recall,
        double meanReciprocalRank
) {
    public RagEvaluationMetricAtK {
        if (cutoff <= 0 || caseCount <= 0
                || !validRate(hitRate) || !validRate(recall)
                || !validRate(meanReciprocalRank)) {
            throw new IllegalArgumentException("Evaluation metric is invalid");
        }
    }

    private static boolean validRate(double value) {
        return Double.isFinite(value) && value >= 0.0d && value <= 1.0d;
    }
}

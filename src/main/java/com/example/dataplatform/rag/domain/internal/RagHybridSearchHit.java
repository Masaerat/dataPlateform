package com.example.dataplatform.rag.domain.internal;

import java.util.Objects;

public record RagHybridSearchHit(
        int rank,
        double rrfScore,
        RagRetrievedChunk chunk,
        Integer bm25Rank,
        Float bm25Score,
        Integer vectorRank,
        Float vectorScore
) {
    public RagHybridSearchHit {
        if (rank <= 0 || !Double.isFinite(rrfScore) || rrfScore <= 0.0d) {
            throw new IllegalArgumentException("Hybrid hit rank and RRF score are invalid");
        }
        Objects.requireNonNull(chunk, "chunk must not be null");
        validateContribution(bm25Rank, bm25Score, "BM25");
        validateContribution(vectorRank, vectorScore, "vector");
        if (bm25Rank == null && vectorRank == null) {
            throw new IllegalArgumentException(
                    "Hybrid hit must contain at least one route contribution");
        }
    }

    private static void validateContribution(Integer routeRank,
                                             Float routeScore,
                                             String routeName) {
        if ((routeRank == null) != (routeScore == null)) {
            throw new IllegalArgumentException(
                    routeName + " rank and score must both be present or absent");
        }
        if (routeRank != null && (routeRank <= 0
                || !Float.isFinite(routeScore) || routeScore < 0.0f)) {
            throw new IllegalArgumentException(routeName + " contribution is invalid");
        }
    }
}

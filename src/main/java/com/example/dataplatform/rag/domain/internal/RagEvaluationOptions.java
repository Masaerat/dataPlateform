package com.example.dataplatform.rag.domain.internal;

import java.util.List;
import java.util.Objects;

public record RagEvaluationOptions(
        List<Integer> cutoffs,
        RagHybridSearchOptions hybridOptions
) {
    public static final List<Integer> DEFAULT_CUTOFFS = List.of(1, 3, 5, 10);

    public RagEvaluationOptions {
        cutoffs = cutoffs == null ? List.of() : List.copyOf(cutoffs);
        Objects.requireNonNull(hybridOptions, "hybridOptions must not be null");
        if (cutoffs.isEmpty()) {
            throw new IllegalArgumentException("cutoffs must not be empty");
        }
        int previous = 0;
        for (Integer cutoff : cutoffs) {
            if (cutoff == null || cutoff <= previous
                    || cutoff > RagTextSearchRequest.MAX_TOP_K) {
                throw new IllegalArgumentException(
                        "cutoffs must be strictly increasing and within the retrieval limit");
            }
            previous = cutoff;
        }
        if (previous > hybridOptions.bm25CandidateTopK()
                || previous > hybridOptions.vectorCandidateTopK()) {
            throw new IllegalArgumentException(
                    "The largest cutoff must not exceed either candidate depth");
        }
    }

    public static RagEvaluationOptions defaults() {
        return new RagEvaluationOptions(
                DEFAULT_CUTOFFS,
                new RagHybridSearchOptions(
                        RagHybridSearchOptions.DEFAULT_BM25_CANDIDATE_TOP_K,
                        RagHybridSearchOptions.DEFAULT_VECTOR_CANDIDATE_TOP_K,
                        RagHybridSearchOptions.DEFAULT_RRF_K));
    }

    public int maximumCutoff() {
        return cutoffs.getLast();
    }
}

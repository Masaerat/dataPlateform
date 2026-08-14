package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;

public record RagHybridSearchOptions(
        int bm25CandidateTopK,
        int vectorCandidateTopK,
        int rrfK
) {
    public static final int DEFAULT_BM25_CANDIDATE_TOP_K = 100;
    public static final int DEFAULT_VECTOR_CANDIDATE_TOP_K = 100;
    public static final int DEFAULT_RRF_K = 60;

    public RagHybridSearchOptions {
        validateCandidateTopK(bm25CandidateTopK, "bm25CandidateTopK");
        validateCandidateTopK(vectorCandidateTopK, "vectorCandidateTopK");
        if (rrfK <= 0) {
            throw inputFailure("rrfK must be greater than zero");
        }
    }

    private static void validateCandidateTopK(int candidateTopK, String name) {
        if (candidateTopK <= 0 || candidateTopK > RagTextSearchRequest.MAX_TOP_K) {
            throw inputFailure(name + " must be between 1 and "
                    + RagTextSearchRequest.MAX_TOP_K);
        }
    }

    private static BusinessException inputFailure(String message) {
        return new BusinessException(ErrorCode.RAG_RETRIEVAL_INPUT_INVALID, message);
    }
}

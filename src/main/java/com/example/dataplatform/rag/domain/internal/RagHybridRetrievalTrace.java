package com.example.dataplatform.rag.domain.internal;

import java.util.Objects;

public record RagHybridRetrievalTrace(
        RagTextSearchResult bm25Result,
        RagVectorSearchResult vectorResult,
        RagHybridSearchResult hybridResult
) {
    public RagHybridRetrievalTrace {
        Objects.requireNonNull(bm25Result, "bm25Result must not be null");
        Objects.requireNonNull(vectorResult, "vectorResult must not be null");
        Objects.requireNonNull(hybridResult, "hybridResult must not be null");
        String versionId = hybridResult.indexVersionId();
        if (!versionId.equals(bm25Result.indexVersionId())
                || !versionId.equals(vectorResult.indexVersionId())) {
            throw new IllegalArgumentException("Trace results must use the same index version");
        }
        RagTextSearchRequest request = hybridResult.request();
        validateRouteRequest(request, bm25Result.request(),
                hybridResult.options().bm25CandidateTopK(), "BM25");
        validateRouteRequest(request, vectorResult.request(),
                hybridResult.options().vectorCandidateTopK(), "vector");
    }

    private static void validateRouteRequest(RagTextSearchRequest finalRequest,
                                             RagTextSearchRequest routeRequest,
                                             int expectedTopK,
                                             String route) {
        if (!finalRequest.queryText().equals(routeRequest.queryText())
                || !finalRequest.workspaceKeys().equals(routeRequest.workspaceKeys())
                || routeRequest.topK() != expectedTopK) {
            throw new IllegalArgumentException(
                    route + " trace request does not match the hybrid request");
        }
    }
}

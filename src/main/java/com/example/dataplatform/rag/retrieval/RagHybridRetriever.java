package com.example.dataplatform.rag.retrieval;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.client.RagEmbeddingClient;
import com.example.dataplatform.rag.domain.internal.RagHybridSearchHit;
import com.example.dataplatform.rag.domain.internal.RagHybridSearchOptions;
import com.example.dataplatform.rag.domain.internal.RagHybridSearchResult;
import com.example.dataplatform.rag.domain.internal.RagHybridRetrievalTrace;
import com.example.dataplatform.rag.domain.internal.RagRetrievedChunk;
import com.example.dataplatform.rag.domain.internal.RagRetrievalIndexSnapshot;
import com.example.dataplatform.rag.domain.internal.RagTextSearchHit;
import com.example.dataplatform.rag.domain.internal.RagTextSearchRequest;
import com.example.dataplatform.rag.domain.internal.RagTextSearchResult;
import com.example.dataplatform.rag.domain.internal.RagVectorSearchResult;
import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class RagHybridRetriever {
    private final RagLuceneRetrievalSupport support;
    private final RagBm25Retriever bm25Retriever;
    private final RagVectorRetriever vectorRetriever;

    public RagHybridRetriever(RagEmbeddingClient embeddingClient,
                              RagLuceneIndexPublisher indexPublisher,
                              ObjectMapper objectMapper) {
        Objects.requireNonNull(embeddingClient, "embeddingClient must not be null");
        Objects.requireNonNull(indexPublisher, "indexPublisher must not be null");
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.support = new RagLuceneRetrievalSupport(indexPublisher, objectMapper);
        this.bm25Retriever = new RagBm25Retriever(indexPublisher, objectMapper);
        this.vectorRetriever = new RagVectorRetriever(
                embeddingClient, indexPublisher, objectMapper);
    }

    public RagHybridSearchResult search(RagTextSearchRequest request) {
        return searchWithTrace(request, defaultOptions()).hybridResult();
    }

    public RagHybridSearchResult search(RagTextSearchRequest request,
                                        RagHybridSearchOptions options) {
        return searchWithTrace(request, options).hybridResult();
    }

    public RagHybridRetrievalTrace searchWithTrace(RagTextSearchRequest request) {
        return searchWithTrace(request, defaultOptions());
    }

    public RagHybridRetrievalTrace searchWithTrace(RagTextSearchRequest request,
                                                   RagHybridSearchOptions options) {
        requireRequestAndOptions(request, options);
        long startedAt = System.nanoTime();
        try {
            RagRetrievalIndexSnapshot snapshot = support.resolveCurrentSnapshot();
            RagTextSearchResult bm25Result = bm25Retriever.search(
                    snapshot, candidateRequest(request, options.bm25CandidateTopK()));
            RagVectorSearchResult vectorResult = vectorRetriever.search(
                    snapshot, candidateRequest(request, options.vectorCandidateTopK()));
            ensureSameSnapshot(snapshot, bm25Result, vectorResult);
            List<RagHybridSearchHit> hits = fuse(
                    bm25Result.hits(), vectorResult.hits(), request.topK(), options.rrfK());
            RagHybridSearchResult hybridResult = new RagHybridSearchResult(
                    snapshot.manifest().versionId(),
                    request,
                    options,
                    vectorResult.queryModel(),
                    vectorResult.queryPromptTokenCount(),
                    vectorResult.queryEmbeddingDuration(),
                    bm25Result.hits().size(),
                    bm25Result.duration(),
                    vectorResult.hits().size(),
                    vectorResult.duration(),
                    hits,
                    Duration.ofNanos(System.nanoTime() - startedAt));
            return new RagHybridRetrievalTrace(bm25Result, vectorResult, hybridResult);
        } catch (BusinessException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new BusinessException(ErrorCode.RAG_RETRIEVAL_FAILED,
                    "Hybrid retrieval failed: " + support.safeMessage(exception));
        }
    }

    private RagHybridSearchOptions defaultOptions() {
        return new RagHybridSearchOptions(
                RagHybridSearchOptions.DEFAULT_BM25_CANDIDATE_TOP_K,
                RagHybridSearchOptions.DEFAULT_VECTOR_CANDIDATE_TOP_K,
                RagHybridSearchOptions.DEFAULT_RRF_K);
    }

    List<RagHybridSearchHit> fuse(List<RagTextSearchHit> bm25Hits,
                                  List<RagTextSearchHit> vectorHits,
                                  int topK,
                                  int rrfK) {
        Map<String, FusionCandidate> candidates = new LinkedHashMap<>();
        addCandidates(candidates, bm25Hits, true);
        addCandidates(candidates, vectorHits, false);

        Comparator<FusionCandidate> comparator = Comparator
                .<FusionCandidate>comparingDouble(candidate -> candidate.rrfScore(rrfK))
                .reversed()
                .thenComparing(Comparator.comparingInt(FusionCandidate::routeCount).reversed())
                .thenComparingInt(FusionCandidate::bestRank)
                .thenComparing(candidate -> candidate.chunk().chunkId());
        List<FusionCandidate> ranked = candidates.values().stream()
                .sorted(comparator)
                .limit(topK)
                .toList();
        List<RagHybridSearchHit> hits = new ArrayList<>(ranked.size());
        for (int index = 0; index < ranked.size(); index++) {
            FusionCandidate candidate = ranked.get(index);
            hits.add(new RagHybridSearchHit(
                    index + 1,
                    candidate.rrfScore(rrfK),
                    candidate.chunk(),
                    candidate.bm25Rank,
                    candidate.bm25Score,
                    candidate.vectorRank,
                    candidate.vectorScore));
        }
        return List.copyOf(hits);
    }

    private void addCandidates(Map<String, FusionCandidate> candidates,
                               List<RagTextSearchHit> hits,
                               boolean bm25) {
        for (RagTextSearchHit hit : hits) {
            RagRetrievedChunk chunk = toRetrievedChunk(hit);
            FusionCandidate candidate = candidates.computeIfAbsent(
                    chunk.chunkId(), ignored -> new FusionCandidate(chunk));
            if (!candidate.chunk().equals(chunk)) {
                throw support.indexInvalid(
                        "Retrieval routes returned inconsistent metadata for chunk "
                                + chunk.chunkId());
            }
            candidate.add(hit, bm25);
        }
    }

    private RagRetrievedChunk toRetrievedChunk(RagTextSearchHit hit) {
        return new RagRetrievedChunk(
                hit.chunkId(),
                hit.documentId(),
                hit.chunkIndex(),
                hit.sectionId(),
                hit.sectionIndex(),
                hit.headingPath(),
                hit.startOffset(),
                hit.endOffset(),
                hit.tokenCount(),
                hit.rawMarkdown(),
                hit.contentHash(),
                hit.primarySource(),
                hit.sources());
    }

    private RagTextSearchRequest candidateRequest(RagTextSearchRequest request,
                                                  int candidateTopK) {
        return new RagTextSearchRequest(
                request.queryText(), request.workspaceKeys(), candidateTopK);
    }

    private void ensureSameSnapshot(RagRetrievalIndexSnapshot snapshot,
                                    RagTextSearchResult bm25Result,
                                    RagVectorSearchResult vectorResult) {
        String expectedVersion = snapshot.manifest().versionId();
        if (!expectedVersion.equals(bm25Result.indexVersionId())
                || !expectedVersion.equals(vectorResult.indexVersionId())) {
            throw support.indexInvalid(
                    "Hybrid retrieval routes did not use the same index snapshot");
        }
    }

    private void requireRequestAndOptions(RagTextSearchRequest request,
                                          RagHybridSearchOptions options) {
        if (request == null || options == null) {
            throw inputFailure("Search request and hybrid options must not be null");
        }
        if (options.bm25CandidateTopK() < request.topK()
                || options.vectorCandidateTopK() < request.topK()) {
            throw inputFailure(
                    "Each hybrid candidate topK must be at least the final topK");
        }
    }

    private BusinessException inputFailure(String message) {
        return new BusinessException(ErrorCode.RAG_RETRIEVAL_INPUT_INVALID, message);
    }

    private final class FusionCandidate {
        private final RagRetrievedChunk chunk;
        private Integer bm25Rank;
        private Float bm25Score;
        private Integer vectorRank;
        private Float vectorScore;

        private FusionCandidate(RagRetrievedChunk chunk) {
            this.chunk = chunk;
        }

        private void add(RagTextSearchHit hit, boolean bm25) {
            if (bm25) {
                if (bm25Rank != null) {
                    throw duplicateRouteHit("BM25", hit.chunkId());
                }
                bm25Rank = hit.rank();
                bm25Score = hit.score();
            } else {
                if (vectorRank != null) {
                    throw duplicateRouteHit("vector", hit.chunkId());
                }
                vectorRank = hit.rank();
                vectorScore = hit.score();
            }
        }

        private BusinessException duplicateRouteHit(String route, String chunkId) {
            return new BusinessException(ErrorCode.RAG_RETRIEVAL_FAILED,
                    route + " retrieval returned duplicate chunk " + chunkId);
        }

        private RagRetrievedChunk chunk() {
            return chunk;
        }

        private int routeCount() {
            return (bm25Rank == null ? 0 : 1) + (vectorRank == null ? 0 : 1);
        }

        private int bestRank() {
            if (bm25Rank == null) {
                return vectorRank;
            }
            if (vectorRank == null) {
                return bm25Rank;
            }
            return Math.min(bm25Rank, vectorRank);
        }

        private double rrfScore(int rrfK) {
            double score = bm25Rank == null ? 0.0d : 1.0d / (rrfK + bm25Rank);
            return score + (vectorRank == null ? 0.0d : 1.0d / (rrfK + vectorRank));
        }
    }
}

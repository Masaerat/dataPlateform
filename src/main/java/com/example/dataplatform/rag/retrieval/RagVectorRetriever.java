package com.example.dataplatform.rag.retrieval;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.client.RagEmbeddingClient;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagRetrievalIndexSnapshot;
import com.example.dataplatform.rag.domain.internal.RagTextSearchRequest;
import com.example.dataplatform.rag.domain.internal.RagVectorSearchResult;
import com.example.dataplatform.rag.index.RagLuceneDocumentFactory;
import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.KnnFloatVectorQuery;
import org.apache.lucene.store.FSDirectory;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

public final class RagVectorRetriever {
    private final RagEmbeddingClient embeddingClient;
    private final RagLuceneRetrievalSupport support;

    public RagVectorRetriever(RagEmbeddingClient embeddingClient,
                              RagLuceneIndexPublisher indexPublisher,
                              ObjectMapper objectMapper) {
        this.embeddingClient = Objects.requireNonNull(
                embeddingClient, "embeddingClient must not be null");
        this.support = new RagLuceneRetrievalSupport(indexPublisher, objectMapper);
    }

    public RagVectorSearchResult search(RagTextSearchRequest request) {
        requireRequest(request);
        long startedAt = System.nanoTime();
        return search(support.resolveCurrentSnapshot(), request, startedAt);
    }

    RagVectorSearchResult search(RagRetrievalIndexSnapshot snapshot,
                                 RagTextSearchRequest request) {
        requireRequest(request);
        return search(snapshot, request, System.nanoTime());
    }

    private RagVectorSearchResult search(RagRetrievalIndexSnapshot snapshot,
                                         RagTextSearchRequest request,
                                         long startedAt) {
        try {
            ensureModelMatches(snapshot);
            RagEmbeddingResult queryEmbedding = embeddingClient.embed(
                    List.of(request.queryText()), RagEmbeddingInputType.QUERY);
            validateQueryEmbedding(snapshot, queryEmbedding);
            float[] queryVector = queryEmbedding.vectors().getFirst().values();

            try (FSDirectory directory = FSDirectory.open(snapshot.indexDirectory());
                 DirectoryReader reader = DirectoryReader.open(directory)) {
                support.validateDocumentCount(reader, snapshot.manifest());
                validateVectorField(reader, snapshot);
                var vectorQuery = new KnnFloatVectorQuery(
                        RagLuceneDocumentFactory.EMBEDDING_VECTOR,
                        queryVector,
                        request.topK(),
                        support.workspaceFilter(request.workspaceKeys()));
                IndexSearcher searcher = new IndexSearcher(reader);
                var topDocs = searcher.search(vectorQuery, request.topK());
                return new RagVectorSearchResult(
                        snapshot.manifest().versionId(),
                        request,
                        queryEmbedding.model(),
                        queryEmbedding.promptTokenCount(),
                        queryEmbedding.duration(),
                        support.toHits(searcher, topDocs),
                        Duration.ofNanos(System.nanoTime() - startedAt));
            }
        } catch (BusinessException exception) {
            throw exception;
        } catch (IOException exception) {
            throw support.indexInvalid("Failed to read the current Lucene vector index: "
                    + support.safeMessage(exception));
        } catch (RuntimeException exception) {
            throw new BusinessException(ErrorCode.RAG_RETRIEVAL_FAILED,
                    "Vector retrieval failed: " + support.safeMessage(exception));
        }
    }

    private void ensureModelMatches(RagRetrievalIndexSnapshot snapshot) {
        if (!snapshot.manifest().model().equals(embeddingClient.model())) {
            throw modelMismatch("Query embedding model does not match the current index model");
        }
    }

    private void validateQueryEmbedding(RagRetrievalIndexSnapshot snapshot,
                                        RagEmbeddingResult result) {
        if (result == null || result.inputType() != RagEmbeddingInputType.QUERY
                || result.inputCount() != 1
                || result.vectors().size() != 1) {
            throw new BusinessException(ErrorCode.RAG_EMBEDDING_RESPONSE_INVALID,
                    "Query embedding result must contain exactly one QUERY vector");
        }
        if (!result.model().equals(snapshot.manifest().model())) {
            throw modelMismatch("Query embedding result does not match the current index model");
        }
    }

    private void validateVectorField(DirectoryReader reader,
                                     RagRetrievalIndexSnapshot snapshot) throws IOException {
        int vectorCount = 0;
        for (var leaf : reader.leaves()) {
            var vectors = leaf.reader().getFloatVectorValues(
                    RagLuceneDocumentFactory.EMBEDDING_VECTOR);
            if (vectors == null
                    || vectors.dimension() != snapshot.manifest().model().dimensions()) {
                throw support.indexInvalid(
                        "Current index vector field does not match its manifest");
            }
            vectorCount += vectors.size();
        }
        if (vectorCount != snapshot.manifest().vectorCount()) {
            throw support.indexInvalid(
                    "Current index vector count does not match its manifest");
        }
    }

    private BusinessException modelMismatch(String message) {
        return new BusinessException(ErrorCode.RAG_RETRIEVAL_MODEL_MISMATCH, message);
    }

    private void requireRequest(RagTextSearchRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.RAG_RETRIEVAL_INPUT_INVALID,
                    "Search request must not be null");
        }
    }
}

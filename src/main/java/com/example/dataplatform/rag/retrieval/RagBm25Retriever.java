package com.example.dataplatform.rag.retrieval;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.domain.internal.RagRetrievalIndexSnapshot;
import com.example.dataplatform.rag.domain.internal.RagTextSearchHit;
import com.example.dataplatform.rag.domain.internal.RagTextSearchRequest;
import com.example.dataplatform.rag.domain.internal.RagTextSearchResult;
import com.example.dataplatform.rag.index.RagLuceneDocumentFactory;
import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.similarities.BM25Similarity;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.util.QueryBuilder;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

public final class RagBm25Retriever {
    private final RagLuceneRetrievalSupport support;

    public RagBm25Retriever(RagLuceneIndexPublisher indexPublisher, ObjectMapper objectMapper) {
        this.support = new RagLuceneRetrievalSupport(indexPublisher, objectMapper);
    }

    public RagTextSearchResult search(RagTextSearchRequest request) {
        requireRequest(request);
        long startedAt = System.nanoTime();
        return search(support.resolveCurrentSnapshot(), request, startedAt);
    }

    RagTextSearchResult search(RagRetrievalIndexSnapshot snapshot,
                               RagTextSearchRequest request) {
        requireRequest(request);
        return search(snapshot, request, System.nanoTime());
    }

    private RagTextSearchResult search(RagRetrievalIndexSnapshot snapshot,
                                       RagTextSearchRequest request,
                                       long startedAt) {
        try (SmartChineseAnalyzer analyzer = new SmartChineseAnalyzer();
             FSDirectory directory = FSDirectory.open(snapshot.indexDirectory());
             DirectoryReader reader = DirectoryReader.open(directory)) {
            support.validateDocumentCount(reader, snapshot.manifest());
            Query textQuery = new QueryBuilder(analyzer).createBooleanQuery(
                    RagLuceneDocumentFactory.EMBEDDING_TEXT,
                    request.queryText(), BooleanClause.Occur.SHOULD);
            if (textQuery == null) {
                return result(snapshot, request, List.of(), startedAt);
            }

            Query filteredQuery = new BooleanQuery.Builder()
                    .add(textQuery, BooleanClause.Occur.MUST)
                    .add(support.workspaceFilter(request.workspaceKeys()),
                            BooleanClause.Occur.FILTER)
                    .build();
            IndexSearcher searcher = new IndexSearcher(reader);
            searcher.setSimilarity(new BM25Similarity());
            var topDocs = searcher.search(filteredQuery, request.topK());
            return result(snapshot, request, support.toHits(searcher, topDocs), startedAt);
        } catch (BusinessException exception) {
            throw exception;
        } catch (IOException exception) {
            throw support.indexInvalid("Failed to read the current Lucene index: "
                    + support.safeMessage(exception));
        } catch (RuntimeException exception) {
            throw new BusinessException(ErrorCode.RAG_RETRIEVAL_FAILED,
                    "BM25 retrieval failed: " + support.safeMessage(exception));
        }
    }

    private RagTextSearchResult result(RagRetrievalIndexSnapshot snapshot,
                                       RagTextSearchRequest request,
                                       List<RagTextSearchHit> hits,
                                       long startedAt) {
        return new RagTextSearchResult(
                snapshot.manifest().versionId(), request, hits,
                Duration.ofNanos(System.nanoTime() - startedAt));
    }

    private void requireRequest(RagTextSearchRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.RAG_RETRIEVAL_INPUT_INVALID,
                    "Search request must not be null");
        }
    }
}

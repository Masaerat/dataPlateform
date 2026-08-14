package com.example.dataplatform.rag.retrieval;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.domain.internal.RagIndexManifest;
import com.example.dataplatform.rag.domain.internal.RagIndexedSource;
import com.example.dataplatform.rag.domain.internal.RagTextSearchHit;
import com.example.dataplatform.rag.domain.internal.RagTextSearchRequest;
import com.example.dataplatform.rag.domain.internal.RagTextSearchResult;
import com.example.dataplatform.rag.index.RagLuceneDocumentFactory;
import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermInSetQuery;
import org.apache.lucene.search.similarities.BM25Similarity;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.QueryBuilder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class RagBm25Retriever {
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<RagIndexedSource>> SOURCE_LIST_TYPE =
            new TypeReference<>() {
            };

    private final RagLuceneIndexPublisher indexPublisher;
    private final ObjectMapper objectMapper;

    public RagBm25Retriever(RagLuceneIndexPublisher indexPublisher, ObjectMapper objectMapper) {
        this.indexPublisher = Objects.requireNonNull(
                indexPublisher, "indexPublisher must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public RagTextSearchResult search(RagTextSearchRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.RAG_RETRIEVAL_INPUT_INVALID,
                    "Search request must not be null");
        }
        long startedAt = System.nanoTime();
        Path indexDirectory = resolveCurrentIndex();
        RagIndexManifest manifest = readManifest(indexDirectory);

        try (SmartChineseAnalyzer analyzer = new SmartChineseAnalyzer();
             FSDirectory directory = FSDirectory.open(indexDirectory);
             DirectoryReader reader = DirectoryReader.open(directory)) {
            if (reader.numDocs() != manifest.chunkCount()) {
                throw indexInvalid("Current index document count does not match its manifest");
            }
            Query textQuery = new QueryBuilder(analyzer).createBooleanQuery(
                    RagLuceneDocumentFactory.EMBEDDING_TEXT,
                    request.queryText(), BooleanClause.Occur.SHOULD);
            if (textQuery == null) {
                return result(manifest, request, List.of(), startedAt);
            }

            Query workspaceFilter = new TermInSetQuery(
                    RagLuceneDocumentFactory.WORKSPACE_KEY,
                    request.workspaceKeys().stream().map(BytesRef::new).toList());
            Query filteredQuery = new BooleanQuery.Builder()
                    .add(textQuery, BooleanClause.Occur.MUST)
                    .add(workspaceFilter, BooleanClause.Occur.FILTER)
                    .build();
            IndexSearcher searcher = new IndexSearcher(reader);
            searcher.setSimilarity(new BM25Similarity());
            var topDocs = searcher.search(filteredQuery, request.topK());
            var storedFields = searcher.storedFields();
            List<RagTextSearchHit> hits = new ArrayList<>(topDocs.scoreDocs.length);
            for (int index = 0; index < topDocs.scoreDocs.length; index++) {
                var scoreDoc = topDocs.scoreDocs[index];
                hits.add(toHit(storedFields.document(scoreDoc.doc), index + 1, scoreDoc.score));
            }
            return result(manifest, request, hits, startedAt);
        } catch (BusinessException exception) {
            throw exception;
        } catch (IOException exception) {
            throw indexInvalid("Failed to read the current Lucene index: "
                    + safeMessage(exception));
        } catch (RuntimeException exception) {
            throw new BusinessException(ErrorCode.RAG_RETRIEVAL_FAILED,
                    "BM25 retrieval failed: " + safeMessage(exception));
        }
    }

    private Path resolveCurrentIndex() {
        try {
            Path current = indexPublisher.currentIndexDirectory();
            if (current == null) {
                throw new BusinessException(ErrorCode.RAG_RETRIEVAL_INDEX_UNAVAILABLE,
                        "No current RAG index has been published");
            }
            return current;
        } catch (BusinessException exception) {
            if (exception.getErrorCode() == ErrorCode.RAG_RETRIEVAL_INDEX_UNAVAILABLE) {
                throw exception;
            }
            throw indexInvalid("Current RAG index pointer is invalid: "
                    + safeMessage(exception));
        }
    }

    private RagIndexManifest readManifest(Path indexDirectory) {
        Path manifestPath = indexDirectory.resolve(RagLuceneIndexPublisher.MANIFEST_FILE);
        if (!Files.isRegularFile(manifestPath, LinkOption.NOFOLLOW_LINKS)
                || Files.isSymbolicLink(manifestPath)) {
            throw indexInvalid("Current index manifest is missing or unsafe");
        }
        try {
            RagIndexManifest manifest = objectMapper.readValue(
                    manifestPath.toFile(), RagIndexManifest.class);
            if (!indexDirectory.getFileName().toString().equals(manifest.versionId())) {
                throw indexInvalid("Current index directory and manifest version do not match");
            }
            return manifest;
        } catch (BusinessException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw indexInvalid("Current index manifest is invalid: " + safeMessage(exception));
        }
    }

    private RagTextSearchHit toHit(Document document, int rank, float score) {
        try {
            RagIndexedSource primarySource = objectMapper.readValue(
                    requiredString(document, RagLuceneDocumentFactory.PRIMARY_SOURCE_JSON),
                    RagIndexedSource.class);
            List<RagIndexedSource> sources = objectMapper.readValue(
                    requiredString(document, RagLuceneDocumentFactory.SOURCES_JSON),
                    SOURCE_LIST_TYPE);
            List<String> headingPath = objectMapper.readValue(
                    requiredString(document, RagLuceneDocumentFactory.HEADING_PATH_JSON),
                    STRING_LIST_TYPE);
            return new RagTextSearchHit(
                    rank,
                    score,
                    requiredString(document, RagLuceneDocumentFactory.CHUNK_ID),
                    requiredString(document, RagLuceneDocumentFactory.DOCUMENT_ID),
                    requiredInteger(document, RagLuceneDocumentFactory.CHUNK_INDEX),
                    requiredString(document, RagLuceneDocumentFactory.SECTION_ID),
                    requiredInteger(document, RagLuceneDocumentFactory.SECTION_INDEX),
                    headingPath,
                    requiredInteger(document, RagLuceneDocumentFactory.START_OFFSET),
                    requiredInteger(document, RagLuceneDocumentFactory.END_OFFSET),
                    requiredInteger(document, RagLuceneDocumentFactory.TOKEN_COUNT),
                    requiredString(document, RagLuceneDocumentFactory.RAW_MARKDOWN),
                    requiredString(document, RagLuceneDocumentFactory.CONTENT_HASH),
                    primarySource,
                    sources
            );
        } catch (BusinessException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw indexInvalid("Stored Lucene document metadata is invalid: "
                    + safeMessage(exception));
        }
    }

    private String requiredString(Document document, String fieldName) {
        String value = document.get(fieldName);
        if (value == null) {
            throw indexInvalid("Stored Lucene field is missing: " + fieldName);
        }
        return value;
    }

    private int requiredInteger(Document document, String fieldName) {
        var field = document.getField(fieldName);
        Number value = field == null ? null : field.numericValue();
        if (value == null) {
            throw indexInvalid("Stored Lucene numeric field is missing: " + fieldName);
        }
        return value.intValue();
    }

    private RagTextSearchResult result(RagIndexManifest manifest,
                                       RagTextSearchRequest request,
                                       List<RagTextSearchHit> hits,
                                       long startedAt) {
        return new RagTextSearchResult(
                manifest.versionId(), request, hits,
                Duration.ofNanos(System.nanoTime() - startedAt));
    }

    private BusinessException indexInvalid(String message) {
        return new BusinessException(ErrorCode.RAG_RETRIEVAL_INDEX_INVALID, message);
    }

    private String safeMessage(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.isBlank()
                ? throwable.getClass().getSimpleName() : message;
    }
}

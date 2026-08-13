package com.example.dataplatform.rag.index;

import com.example.dataplatform.rag.domain.internal.RagCanonicalDocument;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbedding;
import com.example.dataplatform.rag.domain.internal.RagIndexedSource;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.IntPoint;
import org.apache.lucene.document.KnnFloatVectorField;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.VectorSimilarityFunction;

import java.util.List;
import java.util.Objects;

public final class RagLuceneDocumentFactory {
    public static final String CHUNK_ID = "chunk_id";
    public static final String DOCUMENT_ID = "document_id";
    public static final String CHUNK_INDEX = "chunk_index";
    public static final String SECTION_ID = "section_id";
    public static final String SECTION_INDEX = "section_index";
    public static final String START_OFFSET = "start_offset";
    public static final String END_OFFSET = "end_offset";
    public static final String TOKEN_COUNT = "token_count";
    public static final String HEADING_PATH_JSON = "heading_path_json";
    public static final String BLOCK_IDS_JSON = "block_ids_json";
    public static final String RAW_MARKDOWN = "raw_markdown";
    public static final String EMBEDDING_TEXT = "embedding_text";
    public static final String EMBEDDING_VECTOR = "embedding_vector";
    public static final String CONTENT_HASH = "content_hash";
    public static final String WORKSPACE_KEY = "workspace_key";
    public static final String WORKSPACE_NAME = "workspace_name";
    public static final String SOURCE_PATH = "source_path";
    public static final String DENTRY_UUID = "dentry_uuid";
    public static final String DOC_NAME = "doc_name";
    public static final String PRIMARY_SOURCE_JSON = "primary_source_json";
    public static final String SOURCES_JSON = "sources_json";

    private final ObjectMapper objectMapper;

    public RagLuceneDocumentFactory(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public Document create(RagTextChunk chunk,
                           RagChunkEmbedding embedding,
                           RagCanonicalDocument canonicalDocument) {
        Objects.requireNonNull(chunk, "chunk must not be null");
        Objects.requireNonNull(embedding, "embedding must not be null");
        Objects.requireNonNull(canonicalDocument, "canonicalDocument must not be null");
        if (!chunk.chunkId().equals(embedding.chunkId())
                || !chunk.documentId().equals(canonicalDocument.documentId())) {
            throw new IllegalArgumentException("Chunk, embedding and canonical document do not match");
        }

        Document document = new Document();
        document.add(new StringField(CHUNK_ID, chunk.chunkId(), Field.Store.YES));
        document.add(new StringField(DOCUMENT_ID, chunk.documentId(), Field.Store.YES));
        addInteger(document, CHUNK_INDEX, chunk.chunkIndex());
        document.add(new StringField(SECTION_ID, chunk.sectionId(), Field.Store.YES));
        addInteger(document, SECTION_INDEX, chunk.sectionIndex());
        addInteger(document, START_OFFSET, chunk.startOffset());
        addInteger(document, END_OFFSET, chunk.endOffset());
        addInteger(document, TOKEN_COUNT, chunk.tokenCount());
        document.add(new StoredField(HEADING_PATH_JSON, json(chunk.headingPath())));
        document.add(new StoredField(BLOCK_IDS_JSON, json(chunk.blockIds())));
        document.add(new StoredField(RAW_MARKDOWN, chunk.rawMarkdown()));
        document.add(new TextField(EMBEDDING_TEXT, chunk.embeddingText(), Field.Store.YES));
        document.add(new KnnFloatVectorField(
                EMBEDDING_VECTOR, embedding.values(), VectorSimilarityFunction.COSINE));
        document.add(new StringField(CONTENT_HASH, canonicalDocument.contentHash(), Field.Store.YES));

        List<RagIndexedSource> sources = canonicalDocument.sources().stream()
                .map(RagIndexedSource::from)
                .toList();
        for (RagIndexedSource source : sources) {
            document.add(new StringField(WORKSPACE_KEY, source.workspaceKey(), Field.Store.YES));
            document.add(new StringField(WORKSPACE_NAME, source.workspaceName(), Field.Store.YES));
            document.add(new StringField(SOURCE_PATH, source.relativePath(), Field.Store.YES));
            document.add(new StringField(DENTRY_UUID, source.dentryUuid(), Field.Store.YES));
            document.add(new StringField(DOC_NAME, source.docName(), Field.Store.YES));
        }
        document.add(new StoredField(PRIMARY_SOURCE_JSON,
                json(RagIndexedSource.from(canonicalDocument.primarySource()))));
        document.add(new StoredField(SOURCES_JSON, json(sources)));
        return document;
    }

    private void addInteger(Document document, String name, int value) {
        document.add(new IntPoint(name, value));
        document.add(new StoredField(name, value));
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Failed to serialize Lucene document metadata", exception);
        }
    }
}

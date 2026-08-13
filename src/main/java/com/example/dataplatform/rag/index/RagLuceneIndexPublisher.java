package com.example.dataplatform.rag.index;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.RagIndexProperties;
import com.example.dataplatform.rag.domain.internal.RagCanonicalDocument;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbedding;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagChunkingResult;
import com.example.dataplatform.rag.domain.internal.RagIndexManifest;
import com.example.dataplatform.rag.domain.internal.RagIndexPublication;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.VectorEncoding;
import org.apache.lucene.store.FSDirectory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

public final class RagLuceneIndexPublisher {
    public static final String CURRENT_FILE = "CURRENT";
    public static final String MANIFEST_FILE = "manifest.json";
    public static final String VERSIONS_DIRECTORY = "versions";
    public static final String STAGING_DIRECTORY = ".staging";
    private static final String LOCK_FILE = ".publish.lock";
    private static final DateTimeFormatter VERSION_TIME =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS").withZone(ZoneOffset.UTC);
    private static final ConcurrentHashMap<Path, ReentrantLock> PROCESS_LOCKS = new ConcurrentHashMap<>();

    private final Path rootDirectory;
    private final ObjectMapper objectMapper;
    private final RagLuceneDocumentFactory documentFactory;
    private final Clock clock;

    public RagLuceneIndexPublisher(RagIndexProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, Clock.systemUTC());
    }

    RagLuceneIndexPublisher(RagIndexProperties properties, ObjectMapper objectMapper, Clock clock) {
        Objects.requireNonNull(properties, "properties must not be null");
        Path configuredRoot = properties.getRootDirectory();
        if (configuredRoot == null) {
            throw configurationFailure("Index root directory must be configured");
        }
        this.rootDirectory = configuredRoot.toAbsolutePath().normalize();
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.documentFactory = new RagLuceneDocumentFactory(objectMapper);
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public RagIndexPublication publish(RagChunkingResult chunkingResult,
                                       RagChunkEmbeddingResult embeddingResult,
                                       List<RagCanonicalDocument> canonicalDocuments) {
        PublicationInput input = validateInput(chunkingResult, embeddingResult, canonicalDocuments);
        ReentrantLock processLock = PROCESS_LOCKS.computeIfAbsent(rootDirectory, ignored -> new ReentrantLock());
        processLock.lock();
        try {
            prepareRoot();
            Path lockFile = rootDirectory.resolve(LOCK_FILE);
            rejectSymbolicLink(lockFile, "Index publish lock");
            try (FileChannel channel = FileChannel.open(lockFile,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var ignored = channel.lock()) {
                return publishLocked(input);
            }
        } catch (BusinessException exception) {
            throw exception;
        } catch (IOException exception) {
            throw publishFailure("Failed to publish Lucene index: " + exception.getMessage());
        } finally {
            processLock.unlock();
        }
    }

    public Path currentIndexDirectory() {
        try {
            Path current = rootDirectory.resolve(CURRENT_FILE);
            rejectSymbolicLink(current, "Current index pointer");
            if (!Files.isRegularFile(current, LinkOption.NOFOLLOW_LINKS)) {
                return null;
            }
            String versionId = Files.readString(current, StandardCharsets.UTF_8).trim();
            if (!isVersionId(versionId)) {
                throw publishFailure("Current index pointer contains an invalid version ID");
            }
            Path version = rootDirectory.resolve(VERSIONS_DIRECTORY).resolve(versionId).normalize();
            ensureWithin(version, rootDirectory.resolve(VERSIONS_DIRECTORY), "Current index version");
            if (!Files.isDirectory(version, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(version)) {
                throw publishFailure("Current index version is missing or unsafe");
            }
            return version;
        } catch (IOException exception) {
            throw publishFailure("Failed to read current index pointer: " + exception.getMessage());
        }
    }

    private RagIndexPublication publishLocked(PublicationInput input) throws IOException {
        Instant createdAt = clock.instant();
        String versionId = versionId(input, createdAt);
        Path stagingRoot = rootDirectory.resolve(STAGING_DIRECTORY);
        Path staging = stagingRoot.resolve(versionId + "-" + UUID.randomUUID()).normalize();
        Path versionsRoot = rootDirectory.resolve(VERSIONS_DIRECTORY);
        Path published = versionsRoot.resolve(versionId).normalize();
        ensureWithin(staging, stagingRoot, "Index staging directory");
        ensureWithin(published, versionsRoot, "Published index directory");
        if (Files.exists(published, LinkOption.NOFOLLOW_LINKS)) {
            throw publishFailure("Index version already exists: " + versionId);
        }

        RagIndexManifest manifest = manifest(input, versionId, createdAt);
        try {
            createManagedDirectory(stagingRoot, staging);
            writeIndex(staging, input);
            objectMapper.writerWithDefaultPrettyPrinter()
                    .writeValue(staging.resolve(MANIFEST_FILE).toFile(), manifest);
            verifyIndex(staging, manifest);
            moveAtomically(staging, published, ErrorCode.RAG_INDEX_PUBLISH_FAILED,
                    "The filesystem cannot atomically publish the completed index version");
            publishCurrentPointer(versionId);
            return new RagIndexPublication(manifest, published, rootDirectory.resolve(CURRENT_FILE));
        } catch (BusinessException exception) {
            deleteStagingQuietly(staging, stagingRoot);
            throw exception;
        } catch (IOException | RuntimeException exception) {
            deleteStagingQuietly(staging, stagingRoot);
            throw new BusinessException(ErrorCode.RAG_INDEX_BUILD_FAILED,
                    "Failed to build Lucene index: " + safeMessage(exception));
        }
    }

    private PublicationInput validateInput(RagChunkingResult chunkingResult,
                                           RagChunkEmbeddingResult embeddingResult,
                                           List<RagCanonicalDocument> canonicalDocuments) {
        if (chunkingResult == null || embeddingResult == null || canonicalDocuments == null) {
            throw inputFailure("Chunking, embedding and canonical documents must not be null");
        }
        if (!embeddingResult.completed() || embeddingResult.batchFailure() != null) {
            throw inputFailure("Only a completed embedding result can be indexed");
        }
        if (!chunkingResult.oversizedBlocks().isEmpty() || !chunkingResult.splitFailures().isEmpty()
                || !embeddingResult.oversizedBlocks().isEmpty()
                || !embeddingResult.splitFailures().isEmpty()) {
            throw inputFailure("Index publication requires zero upstream chunking diagnostics");
        }
        List<RagTextChunk> chunks = chunkingResult.chunks();
        List<RagChunkEmbedding> embeddings = embeddingResult.embeddings();
        if (chunks.isEmpty() || chunks.size() != embeddings.size()
                || embeddingResult.inputChunks() != chunks.size()) {
            throw inputFailure("Every chunk must have exactly one embedding");
        }

        Map<String, RagCanonicalDocument> documentsById = new HashMap<>();
        for (RagCanonicalDocument document : canonicalDocuments) {
            if (document == null || documentsById.putIfAbsent(document.documentId(), document) != null) {
                throw inputFailure("Canonical document IDs must be non-null and unique");
            }
        }
        Set<String> chunkIds = new HashSet<>();
        Set<String> indexedDocumentIds = new HashSet<>();
        for (int index = 0; index < chunks.size(); index++) {
            RagTextChunk chunk = chunks.get(index);
            RagChunkEmbedding embedding = embeddings.get(index);
            if (!chunkIds.add(chunk.chunkId()) || embedding.inputIndex() != index
                    || !chunk.chunkId().equals(embedding.chunkId())
                    || embedding.values().length != embeddingResult.model().dimensions()) {
                throw inputFailure("Chunk and embedding order, IDs or dimensions do not match");
            }
            if (!documentsById.containsKey(chunk.documentId())) {
                throw inputFailure("Canonical source metadata is missing for document: " + chunk.documentId());
            }
            indexedDocumentIds.add(chunk.documentId());
        }
        int sourceCount = indexedDocumentIds.stream()
                .mapToInt(id -> documentsById.get(id).sources().size())
                .sum();
        return new PublicationInput(chunks, embeddings, documentsById,
                indexedDocumentIds.size(), sourceCount, embeddingResult);
    }

    private void prepareRoot() throws IOException {
        rejectSymbolicLink(rootDirectory, "Index root directory");
        Files.createDirectories(rootDirectory);
        rejectSymbolicLink(rootDirectory, "Index root directory");
        createSafeDirectory(rootDirectory.resolve(VERSIONS_DIRECTORY));
        createSafeDirectory(rootDirectory.resolve(STAGING_DIRECTORY));
    }

    private void createSafeDirectory(Path directory) throws IOException {
        rejectSymbolicLink(directory, "Managed index directory");
        Files.createDirectories(directory);
        rejectSymbolicLink(directory, "Managed index directory");
    }

    private void createManagedDirectory(Path stagingRoot, Path staging) throws IOException {
        ensureWithin(staging, stagingRoot, "Index staging directory");
        if (Files.exists(staging, LinkOption.NOFOLLOW_LINKS)) {
            throw publishFailure("Index staging directory already exists");
        }
        Files.createDirectory(staging);
    }

    private void writeIndex(Path staging, PublicationInput input) throws IOException {
        try (SmartChineseAnalyzer analyzer = new SmartChineseAnalyzer();
             FSDirectory directory = FSDirectory.open(staging);
             IndexWriter writer = new IndexWriter(directory,
                     new IndexWriterConfig(analyzer).setOpenMode(IndexWriterConfig.OpenMode.CREATE))) {
            for (int index = 0; index < input.chunks().size(); index++) {
                RagTextChunk chunk = input.chunks().get(index);
                writer.addDocument(documentFactory.create(chunk, input.embeddings().get(index),
                        input.documentsById().get(chunk.documentId())));
            }
            writer.commit();
        }
    }

    private void verifyIndex(Path staging, RagIndexManifest manifest) throws IOException {
        try (FSDirectory directory = FSDirectory.open(staging);
             DirectoryReader reader = DirectoryReader.open(directory)) {
            int vectorCount = 0;
            for (var leaf : reader.leaves()) {
                var vectorValues = leaf.reader().getFloatVectorValues(
                        RagLuceneDocumentFactory.EMBEDDING_VECTOR);
                if (vectorValues == null
                        || vectorValues.dimension() != manifest.model().dimensions()
                        || vectorValues.getVectorByteLength()
                        != manifest.model().dimensions() * Float.BYTES
                        || vectorValues.getEncoding() != VectorEncoding.FLOAT32) {
                    throw new BusinessException(ErrorCode.RAG_INDEX_BUILD_FAILED,
                            "Lucene vector field does not match the embedding model");
                }
                vectorCount += vectorValues.size();
            }
            if (reader.numDocs() != manifest.chunkCount() || vectorCount != manifest.vectorCount()) {
                throw new BusinessException(ErrorCode.RAG_INDEX_BUILD_FAILED,
                        "Lucene index verification count does not match the manifest");
            }
        }
    }

    private void publishCurrentPointer(String versionId) {
        Path temporary = rootDirectory.resolve("." + CURRENT_FILE + "." + UUID.randomUUID() + ".tmp");
        Path current = rootDirectory.resolve(CURRENT_FILE);
        try {
            rejectSymbolicLink(current, "Current index pointer");
            try (FileChannel channel = FileChannel.open(temporary,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                ByteBuffer content = ByteBuffer.wrap((versionId + System.lineSeparator())
                        .getBytes(StandardCharsets.UTF_8));
                while (content.hasRemaining()) {
                    channel.write(content);
                }
                channel.force(true);
            }
            moveAtomically(temporary, current, ErrorCode.RAG_INDEX_PUBLISH_FAILED,
                    "The filesystem cannot atomically replace the current index pointer");
        } catch (BusinessException exception) {
            deleteFileQuietly(temporary);
            throw exception;
        } catch (IOException exception) {
            deleteFileQuietly(temporary);
            throw publishFailure("Failed to publish the current index pointer: "
                    + safeMessage(exception));
        }
    }

    private void deleteFileQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // A temporary pointer file is never consulted by index readers.
        }
    }

    private void moveAtomically(Path source, Path target, ErrorCode errorCode, String message) {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            throw new BusinessException(errorCode, message);
        } catch (IOException exception) {
            throw new BusinessException(errorCode, message + ": " + safeMessage(exception));
        }
    }

    private RagIndexManifest manifest(PublicationInput input, String versionId, Instant createdAt) {
        return new RagIndexManifest(
                RagIndexManifest.CURRENT_SCHEMA_VERSION,
                versionId,
                createdAt.toString(),
                input.embeddingResult().model(),
                input.chunks().size(),
                input.embeddings().size(),
                input.canonicalDocumentCount(),
                input.sourceCount(),
                input.embeddingResult().promptTokenCount()
        );
    }

    private String versionId(PublicationInput input, Instant createdAt) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(input.embeddingResult().model().provider().name().getBytes(StandardCharsets.UTF_8));
            digest.update(input.embeddingResult().model().modelName().getBytes(StandardCharsets.UTF_8));
            for (RagTextChunk chunk : input.chunks()) {
                digest.update((byte) 0);
                digest.update(chunk.chunkId().getBytes(StandardCharsets.UTF_8));
            }
            return "idx_" + VERSION_TIME.format(createdAt) + "_"
                    + HexFormat.of().formatHex(digest.digest(), 0, 8);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private void deleteStagingQuietly(Path staging, Path stagingRoot) {
        try {
            ensureWithin(staging, stagingRoot, "Index staging directory");
            if (!Files.exists(staging, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            if (Files.isSymbolicLink(staging)) {
                Files.delete(staging);
                return;
            }
            try (var paths = Files.walk(staging)) {
                for (Path path : paths.sorted((left, right) -> right.getNameCount() - left.getNameCount())
                        .toList()) {
                    Files.deleteIfExists(path);
                }
            }
        } catch (IOException ignored) {
            // A failed cleanup cannot make an unpublished staging directory current.
        }
    }

    private void rejectSymbolicLink(Path path, String label) {
        if (Files.isSymbolicLink(path)) {
            throw configurationFailure(label + " must not be a symbolic link");
        }
    }

    private void ensureWithin(Path path, Path root, String label) {
        Path normalizedPath = path.toAbsolutePath().normalize();
        Path normalizedRoot = root.toAbsolutePath().normalize();
        if (!normalizedPath.startsWith(normalizedRoot) || normalizedPath.equals(normalizedRoot)) {
            throw configurationFailure(label + " escapes its managed directory");
        }
    }

    private boolean isVersionId(String value) {
        return value != null && value.matches("idx_[0-9]{17}_[0-9a-f]{16}");
    }

    private String safeMessage(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.isBlank() ? throwable.getClass().getSimpleName() : message;
    }

    private BusinessException configurationFailure(String message) {
        return new BusinessException(ErrorCode.RAG_INDEX_CONFIGURATION_INVALID, message);
    }

    private BusinessException inputFailure(String message) {
        return new BusinessException(ErrorCode.RAG_INDEX_INPUT_INVALID, message);
    }

    private BusinessException publishFailure(String message) {
        return new BusinessException(ErrorCode.RAG_INDEX_PUBLISH_FAILED, message);
    }

    private record PublicationInput(
            List<RagTextChunk> chunks,
            List<RagChunkEmbedding> embeddings,
            Map<String, RagCanonicalDocument> documentsById,
            int canonicalDocumentCount,
            int sourceCount,
            RagChunkEmbeddingResult embeddingResult
    ) {
    }
}

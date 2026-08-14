package com.example.dataplatform.rag.pipeline;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.client.RagEmbeddingClient;
import com.example.dataplatform.rag.component.RagChunkEmbeddingProcessor;
import com.example.dataplatform.rag.component.RagDocumentCanonicalizer;
import com.example.dataplatform.rag.component.RagMarkdownSegmenter;
import com.example.dataplatform.rag.component.RagSnapshotReader;
import com.example.dataplatform.rag.component.RagTextChunker;
import com.example.dataplatform.rag.component.RagTokenCounter;
import com.example.dataplatform.rag.domain.internal.RagCanonicalizationResult;
import com.example.dataplatform.rag.domain.internal.RagChunkEmbeddingResult;
import com.example.dataplatform.rag.domain.internal.RagChunkingOptions;
import com.example.dataplatform.rag.domain.internal.RagChunkingResult;
import com.example.dataplatform.rag.domain.internal.RagIndexBuildReport;
import com.example.dataplatform.rag.domain.internal.RagIndexBuildTimings;
import com.example.dataplatform.rag.domain.internal.RagIndexPublication;
import com.example.dataplatform.rag.domain.internal.RagSegmentationResult;
import com.example.dataplatform.rag.domain.internal.RagSnapshotScanResult;
import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;

public final class RagIndexBuildPipeline {
    private static final Logger log = LoggerFactory.getLogger(RagIndexBuildPipeline.class);

    private final RagSnapshotReader snapshotReader;
    private final RagDocumentCanonicalizer canonicalizer;
    private final RagMarkdownSegmenter segmenter;
    private final RagTextChunker chunker;
    private final RagChunkEmbeddingProcessor embeddingProcessor;
    private final RagLuceneIndexPublisher indexPublisher;

    public RagIndexBuildPipeline(ObjectMapper objectMapper,
                                 RagTokenCounter tokenCounter,
                                 RagEmbeddingClient embeddingClient,
                                 RagLuceneIndexPublisher indexPublisher) {
        this(objectMapper, tokenCounter, embeddingClient, indexPublisher,
                RagChunkingOptions.defaults());
    }

    public RagIndexBuildPipeline(ObjectMapper objectMapper,
                                 RagTokenCounter tokenCounter,
                                 RagEmbeddingClient embeddingClient,
                                 RagLuceneIndexPublisher indexPublisher,
                                 RagChunkingOptions chunkingOptions) {
        this.snapshotReader = new RagSnapshotReader(
                Objects.requireNonNull(objectMapper, "objectMapper must not be null"));
        this.canonicalizer = new RagDocumentCanonicalizer();
        this.segmenter = new RagMarkdownSegmenter();
        this.chunker = new RagTextChunker(
                Objects.requireNonNull(tokenCounter, "tokenCounter must not be null"),
                Objects.requireNonNull(chunkingOptions, "chunkingOptions must not be null"));
        this.embeddingProcessor = new RagChunkEmbeddingProcessor(
                Objects.requireNonNull(embeddingClient, "embeddingClient must not be null"));
        this.indexPublisher = Objects.requireNonNull(indexPublisher,
                "indexPublisher must not be null");
    }

    public RagIndexBuildReport build(Path exportedRoot) {
        if (exportedRoot == null) {
            throw new BusinessException(ErrorCode.RAG_INDEX_PIPELINE_INPUT_INVALID,
                    "Exported root must not be null");
        }
        Path normalizedRoot = exportedRoot.toAbsolutePath().normalize();
        long totalStartedAt = System.nanoTime();
        String stage = "SNAPSHOT_SCAN";
        try {
            Timed<RagSnapshotScanResult> scan = measure(() -> snapshotReader.scan(normalizedRoot));
            requireCompleteSnapshot(scan.value());
            log.info("RAG index build scanned {} source documents and accepted {} "
                            + "explicit exclusions from {}",
                    scan.value().documents().size(), scan.value().sourceExclusions().size(),
                    normalizedRoot);

            stage = "CANONICALIZATION";
            Timed<RagCanonicalizationResult> canonicalization = measure(
                    () -> canonicalizer.canonicalize(scan.value().documents()));
            requireCanonicalDocuments(canonicalization.value());

            stage = "SEGMENTATION";
            Timed<RagSegmentationResult> segmentation = measure(
                    () -> segmenter.segment(canonicalization.value().documents()));

            stage = "CHUNKING";
            Timed<RagChunkingResult> chunking = measure(
                    () -> chunker.chunk(segmentation.value()));
            requireCompleteChunks(chunking.value());
            log.info("RAG index build created {} chunks from {} canonical documents",
                    chunking.value().chunks().size(), canonicalization.value().canonicalDocuments());

            stage = "EMBEDDING";
            Timed<RagChunkEmbeddingResult> embedding = measure(
                    () -> embeddingProcessor.embed(chunking.value()));
            requireCompleteEmbeddings(chunking.value(), embedding.value());

            stage = "PUBLICATION";
            Timed<RagIndexPublication> publication = measure(() -> indexPublisher.publish(
                    chunking.value(), embedding.value(), canonicalization.value().documents()));
            Duration total = elapsed(totalStartedAt);
            RagIndexBuildReport report = new RagIndexBuildReport(
                    normalizedRoot,
                    scan.value().documents().size(),
                    scan.value().sourceExclusions().size(),
                    scan.value().coverageFailures().size(),
                    scan.value().issues().size(),
                    canonicalization.value().canonicalDocuments(),
                    canonicalization.value().duplicateOccurrences(),
                    segmentation.value().sections(),
                    segmentation.value().blocks(),
                    chunking.value().chunks().size(),
                    chunking.value().oversizedBlocks().size(),
                    chunking.value().splitFailures().size(),
                    embedding.value().embeddings().size(),
                    embedding.value().attemptedBatches(),
                    embedding.value().successfulBatches(),
                    embedding.value().promptTokenCount(),
                    embedding.value().model(),
                    publication.value(),
                    new RagIndexBuildTimings(
                            scan.duration(),
                            canonicalization.duration(),
                            segmentation.duration(),
                            chunking.duration(),
                            embedding.duration(),
                            publication.duration(),
                            total)
            );
            log.info("RAG index build published version {} with {} vectors in {} ms",
                    report.publication().manifest().versionId(), report.embeddings(),
                    report.timings().total().toMillis());
            return report;
        } catch (BusinessException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new BusinessException(ErrorCode.RAG_INDEX_PIPELINE_FAILED,
                    "RAG index build failed during " + stage + ": " + safeMessage(exception));
        }
    }

    private void requireCompleteSnapshot(RagSnapshotScanResult result) {
        if (result.documents().isEmpty()) {
            throw incomplete("Snapshot contains no readable documents");
        }
        if (!result.coverageFailures().isEmpty()) {
            throw incomplete("Snapshot reports " + result.coverageFailures().size()
                    + " source coverage failures");
        }
        if (!result.issues().isEmpty()) {
            var first = result.issues().getFirst();
            throw incomplete("Snapshot contains " + result.issues().size()
                    + " issues; first=" + first.code() + " at "
                    + first.workspaceKey() + "/" + first.relativePath());
        }
    }

    private void requireCanonicalDocuments(RagCanonicalizationResult result) {
        if (result.documents().isEmpty()) {
            throw incomplete("Canonicalization produced no documents");
        }
    }

    private void requireCompleteChunks(RagChunkingResult result) {
        if (result.chunks().isEmpty()) {
            throw incomplete("Chunking produced no chunks");
        }
        if (result.chunkedDocuments() != result.inputDocuments()) {
            throw incomplete("Chunking omitted "
                    + (result.inputDocuments() - result.chunkedDocuments()) + " documents");
        }
        if (!result.oversizedBlocks().isEmpty() || !result.splitFailures().isEmpty()) {
            throw incomplete("Chunking produced " + result.oversizedBlocks().size()
                    + " oversized blocks and " + result.splitFailures().size()
                    + " split failures");
        }
    }

    private void requireCompleteEmbeddings(RagChunkingResult chunking,
                                           RagChunkEmbeddingResult embedding) {
        if (!embedding.completed() || embedding.batchFailure() != null) {
            String failure = embedding.batchFailure() == null
                    ? "unknown failure"
                    : embedding.batchFailure().errorCode().name() + " at batch "
                    + embedding.batchFailure().batchIndex();
            throw incomplete("Embedding stopped after " + embedding.embeddings().size()
                    + " of " + chunking.chunks().size() + " chunks: " + failure);
        }
        if (embedding.embeddings().size() != chunking.chunks().size()) {
            throw incomplete("Embedding count does not match chunk count");
        }
    }

    private <T> Timed<T> measure(ThrowingSupplier<T> supplier) {
        long startedAt = System.nanoTime();
        T value = supplier.get();
        return new Timed<>(value, elapsed(startedAt));
    }

    private Duration elapsed(long startedAt) {
        return Duration.ofNanos(System.nanoTime() - startedAt);
    }

    private BusinessException incomplete(String message) {
        return new BusinessException(ErrorCode.RAG_INDEX_PIPELINE_INCOMPLETE, message);
    }

    private String safeMessage(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.isBlank()
                ? throwable.getClass().getSimpleName()
                : message;
    }

    @FunctionalInterface
    private interface ThrowingSupplier<T> {
        T get();
    }

    private record Timed<T>(T value, Duration duration) {
    }
}

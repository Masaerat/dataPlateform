package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class DingtalkDocumentTaskScheduler {
    private final DingtalkExportDocumentMapper documentMapper;
    private final DingtalkDocumentExportWorker worker;
    private final Executor executor;
    private final DingtalkExportProgressService progressService;
    private final Duration documentTimeout;

    @Autowired
    public DingtalkDocumentTaskScheduler(DingtalkExportDocumentMapper documentMapper,
                                                DingtalkDocumentExportWorker worker,
                                                @Qualifier("dingtalkDocumentExecutor") Executor executor,
                                                DingtalkExportProgressService progressService,
                                                DingtalkExportProperties properties) {
        this(documentMapper, worker, executor, progressService,
                Duration.ofSeconds(properties.getDocumentTimeoutSeconds()));
    }

    public DingtalkDocumentTaskScheduler(DingtalkExportDocumentMapper documentMapper,
                                                DingtalkDocumentExportWorker worker,
                                                Executor executor,
                                                DingtalkExportProgressService progressService,
                                                Duration documentTimeout) {
        this.documentMapper = documentMapper;
        this.worker = worker;
        this.executor = executor;
        this.progressService = progressService;
        this.documentTimeout = documentTimeout == null || documentTimeout.isNegative() || documentTimeout.isZero()
                ? Duration.ofSeconds(600)
                : documentTimeout;
    }

    
    public void process(String operatorId, String jobId, Path jobOutputRoot) {
        var pendingDocuments = documentMapper.findByJobIdAndStatus(jobId, DingtalkExportDocumentStatus.PENDING);
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (var document : pendingDocuments) {
            AtomicBoolean terminalUpdated = new AtomicBoolean(false);
            CompletableFuture<Void> future = CompletableFuture.runAsync(() -> {
                document.setStatus(DingtalkExportDocumentStatus.RUNNING);
                document.setStartedAt(LocalDateTime.now());
                document.setUpdatedAt(LocalDateTime.now());
                documentMapper.updateProgress(document);
                progressService.refreshCounts(jobId);
                var result = worker.exportDocument(operatorId, document, jobOutputRoot);
                if (terminalUpdated.compareAndSet(false, true)) {
                    result.setUpdatedAt(LocalDateTime.now());
                    documentMapper.updateProgress(result);
                    progressService.refreshCounts(jobId);
                }
            }, executor)
                    .orTimeout(documentTimeout.toMillis(), TimeUnit.MILLISECONDS)
                    .exceptionally(exception -> {
                        if (terminalUpdated.compareAndSet(false, true)) {
                            markFailed(jobId, document, exception);
                        }
                        return null;
                    });
            futures.add(future);
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
    }

    private void markFailed(String jobId, com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument document, Throwable exception) {
        document.setStatus(DingtalkExportDocumentStatus.FAILED);
        document.setErrorCode(errorCode(exception));
        document.setErrorMessage(errorMessage(exception));
        document.setFinishedAt(LocalDateTime.now());
        document.setUpdatedAt(LocalDateTime.now());
        documentMapper.updateProgress(document);
        progressService.refreshCounts(jobId);
    }

    private String errorCode(Throwable exception) {
        Throwable cause = unwrap(exception);
        return cause instanceof TimeoutException
                ? ErrorCode.DINGTALK_EXPORT_TIMEOUT.name()
                : ErrorCode.DINGTALK_EXPORT_FAILED.name();
    }

    private String errorMessage(Throwable exception) {
        Throwable cause = unwrap(exception);
        if (cause instanceof TimeoutException) {
            return "Document export timed out after " + documentTimeout.toSeconds() + " seconds";
        }
        return cause.getMessage() == null ? cause.toString() : cause.getMessage();
    }

    private Throwable unwrap(Throwable exception) {
        Throwable current = exception;
        while (current.getCause() != null
                && (current instanceof java.util.concurrent.CompletionException
                || current instanceof java.util.concurrent.ExecutionException)) {
            current = current.getCause();
        }
        return current;
    }
}

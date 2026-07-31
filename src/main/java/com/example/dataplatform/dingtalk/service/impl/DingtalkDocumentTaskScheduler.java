package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import lombok.extern.slf4j.Slf4j;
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

/**
 * 按配置并发调度钉钉文档导出任务，并同步任务进度。
 */
@Slf4j
@Service
public class DingtalkDocumentTaskScheduler {
    private final DingtalkExportDocumentMapper documentMapper;
    private final DingtalkDocumentExportWorker worker;
    private final Executor executor;
    private final DingtalkExportProgressService progressService;
    private final Duration documentTimeout;

    /**
     * 创建 DingtalkDocumentTaskScheduler 实例并注入所需依赖。
     */
    @Autowired
    public DingtalkDocumentTaskScheduler(DingtalkExportDocumentMapper documentMapper,
                                                DingtalkDocumentExportWorker worker,
                                                @Qualifier("dingtalkDocumentExecutor") Executor executor,
                                                DingtalkExportProgressService progressService,
                                                DingtalkExportProperties properties) {
        this(documentMapper, worker, executor, progressService,
                Duration.ofSeconds(properties.getDocumentTimeoutSeconds()));
    }

    /**
     * 创建 DingtalkDocumentTaskScheduler 实例并注入所需依赖。
     */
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

    
    /**
     * 并发处理指定任务下所有待导出的文档，并等待调度完成。
     */
    public void process(String operatorId, String jobId, Path jobOutputRoot) {
        var pendingDocuments = documentMapper.findByJobIdAndStatus(jobId, DingtalkExportDocumentStatus.PENDING);
        log.info("Scheduling DingTalk export documents, jobId={}, pendingDocuments={}, outputRoot={}",
                jobId, pendingDocuments.size(), jobOutputRoot);
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (var document : pendingDocuments) {
            AtomicBoolean terminalUpdated = new AtomicBoolean(false);
            CompletableFuture<Void> future = CompletableFuture.runAsync(() -> {
                document.setStatus(DingtalkExportDocumentStatus.RUNNING);
                document.setStartedAt(LocalDateTime.now());
                document.setUpdatedAt(LocalDateTime.now());
                documentMapper.updateProgress(document);
                log.debug("Started DingTalk document export task, jobId={}, dentryUuid={}, docName={}",
                        jobId, document.getDentryUuid(), document.getDocName());
                progressService.refreshCounts(jobId);
                var result = worker.exportDocument(operatorId, document, jobOutputRoot);
                if (terminalUpdated.compareAndSet(false, true)) {
                    result.setUpdatedAt(LocalDateTime.now());
                    documentMapper.updateProgress(result);
                    log.debug("Updated DingTalk document export result, jobId={}, dentryUuid={}, docName={}, status={}",
                            jobId, result.getDentryUuid(), result.getDocName(), result.getStatus());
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
        log.info("Completed DingTalk document scheduling, jobId={}, scheduledDocuments={}",
                jobId, pendingDocuments.size());
    }

    /**
     * 在异步任务异常或超时时标记文档失败并刷新任务进度。
     */
    private void markFailed(String jobId, com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument document, Throwable exception) {
        document.setStatus(DingtalkExportDocumentStatus.FAILED);
        document.setErrorCode(errorCode(exception));
        document.setErrorMessage(errorMessage(exception));
        document.setFinishedAt(LocalDateTime.now());
        document.setUpdatedAt(LocalDateTime.now());
        documentMapper.updateProgress(document);
        progressService.refreshCounts(jobId);
        Throwable cause = unwrap(exception);
        if (cause instanceof TimeoutException) {
            log.warn("DingTalk document export timed out, jobId={}, dentryUuid={}, docName={}, timeoutSeconds={}",
                    jobId, document.getDentryUuid(), document.getDocName(), documentTimeout.toSeconds());
        } else {
            log.error("DingTalk document export task failed before worker result, jobId={}, dentryUuid={}, docName={}, message={}",
                    jobId, document.getDentryUuid(), document.getDocName(), cause.getMessage(), cause);
        }
    }

    /**
     * 将异步异常转换为文档导出错误码。
     */
    private String errorCode(Throwable exception) {
        Throwable cause = unwrap(exception);
        return cause instanceof TimeoutException
                ? ErrorCode.DINGTALK_EXPORT_TIMEOUT.name()
                : ErrorCode.DINGTALK_EXPORT_FAILED.name();
    }

    /**
     * 将异步异常转换为可持久化的错误消息。
     */
    private String errorMessage(Throwable exception) {
        Throwable cause = unwrap(exception);
        if (cause instanceof TimeoutException) {
            return "Document export timed out after " + documentTimeout.toSeconds() + " seconds";
        }
        return cause.getMessage() == null ? cause.toString() : cause.getMessage();
    }

    /**
     * 展开 CompletableFuture 包装异常以获取真正的失败原因。
     */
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

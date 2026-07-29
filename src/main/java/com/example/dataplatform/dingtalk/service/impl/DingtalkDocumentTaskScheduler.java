package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@Service
public class DingtalkDocumentTaskScheduler {
    private final DingtalkExportDocumentMapper documentMapper;
    private final DingtalkDocumentExportWorker worker;
    private final Executor executor;

    public DingtalkDocumentTaskScheduler(DingtalkExportDocumentMapper documentMapper,
                                                DingtalkDocumentExportWorker worker,
                                                @Qualifier("dingtalkExportExecutor") Executor executor) {
        this.documentMapper = documentMapper;
        this.worker = worker;
        this.executor = executor;
    }

    
    public void process(String operatorId, String jobId, Path jobOutputRoot) {
        var pendingDocuments = documentMapper.findByJobIdAndStatus(jobId, DingtalkExportDocumentStatus.PENDING);
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (var document : pendingDocuments) {
            futures.add(CompletableFuture.runAsync(() -> {
                document.setStatus(DingtalkExportDocumentStatus.RUNNING);
                document.setStartedAt(LocalDateTime.now());
                document.setUpdatedAt(LocalDateTime.now());
                documentMapper.updateProgress(document);
                var result = worker.exportDocument(operatorId, document, jobOutputRoot);
                result.setUpdatedAt(LocalDateTime.now());
                documentMapper.updateProgress(result);
            }, executor));
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
    }
}

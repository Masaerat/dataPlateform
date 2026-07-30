package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.dingtalk.domain.dto.DingtalkMarkdownExportCreateRequest;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportJob;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkDocumentSyncState;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportJobMapper;
import com.example.dataplatform.dingtalk.mapper.DingtalkDocumentSyncStateMapper;
import com.example.dataplatform.dingtalk.service.DingtalkMarkdownExportService;
import com.example.dataplatform.dingtalk.domain.internal.CollectedDingtalkDocument;
import com.example.dataplatform.dingtalk.domain.internal.DingtalkDocumentExportPlan;
import com.example.dataplatform.common.util.SafePathUtil;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportCreateResponse;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportJobResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@Slf4j
@Service
public class DingtalkMarkdownExportServiceImpl implements DingtalkMarkdownExportService {
    private static final int DOCUMENT_INSERT_BATCH_SIZE = 500;
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final DingtalkExportJobMapper jobMapper;
    private final DingtalkExportDocumentMapper documentMapper;
    private final WikiPathParser pathParser;
    private final DingtalkWikiPathResolver pathResolver;
    private final DingtalkDocumentCollector documentCollector;
    private final DingtalkDocumentTaskScheduler taskScheduler;
    private final DingtalkDocumentIncrementalPlanner incrementalPlanner;
    private final DingtalkDocumentSyncStateMapper syncStateMapper;
    private final Executor executor;
    private final ObjectMapper objectMapper;
    private final DingtalkExportProperties properties;

    public DingtalkMarkdownExportServiceImpl(DingtalkExportJobMapper jobMapper,
                                             DingtalkExportDocumentMapper documentMapper,
                                             WikiPathParser pathParser,
                                             DingtalkWikiPathResolver pathResolver,
                                             DingtalkDocumentCollector documentCollector,
                                             DingtalkDocumentTaskScheduler taskScheduler,
                                             DingtalkDocumentIncrementalPlanner incrementalPlanner,
                                             DingtalkDocumentSyncStateMapper syncStateMapper,
                                             @Qualifier("dingtalkJobExecutor") Executor executor,
                                             ObjectMapper objectMapper,
                                             DingtalkExportProperties properties) {
        this.jobMapper = jobMapper;
        this.documentMapper = documentMapper;
        this.pathParser = pathParser;
        this.pathResolver = pathResolver;
        this.documentCollector = documentCollector;
        this.taskScheduler = taskScheduler;
        this.incrementalPlanner = incrementalPlanner;
        this.syncStateMapper = syncStateMapper;
        this.executor = executor;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    @Override
    public DingtalkMarkdownExportCreateResponse create(DingtalkMarkdownExportCreateRequest request) {
        var parsed = pathParser.parse(request.getWikiPath());
        String operatorId = resolveOperatorId();
        String jobId = newJobId();
        Path outputRoot = SafePathUtil.resolveOutputRoot(request.getOutputDirectory(), jobId);
        LocalDateTime now = LocalDateTime.now();

        DingtalkExportJob job = new DingtalkExportJob();
        job.setJobId(jobId);
        job.setOperatorId(operatorId);
        job.setWikiPath(request.getWikiPath());
        job.setWorkspaceName(parsed.workspaceName());
        job.setFolderPathJson(toJsonArray(parsed.folderPath()));
        job.setIncludeSubfolders(request.getIncludeSubfolders() == null || request.getIncludeSubfolders());
        job.setOutputDirectory(outputRoot.toString());
        job.setStatus(DingtalkExportJobStatus.PENDING);
        job.setTotalDocs(0);
        job.setExportedDocs(0);
        job.setFailedDocs(0);
        job.setPendingDocs(0);
        job.setRunningDocs(0);
        job.setMessage("Export job created");
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        jobMapper.insert(job);
        log.info("Created DingTalk markdown export job, jobId={}, wikiPath={}, workspaceName={}, includeSubfolders={}, outputDirectory={}",
                jobId, request.getWikiPath(), parsed.workspaceName(), job.getIncludeSubfolders(), outputRoot);

        CompletableFuture.runAsync(() -> runJob(jobId), executor);
        return new DingtalkMarkdownExportCreateResponse(jobId, DingtalkExportJobStatus.PENDING);
    }

    @Override
    public DingtalkMarkdownExportJobResponse get(String jobId) {
        DingtalkExportJob job = jobMapper.findByJobId(jobId);
        if (job == null) {
            throw new BusinessException(ErrorCode.EXPORT_JOB_NOT_FOUND, "Export job not found: " + jobId);
        }
        log.debug("Loaded DingTalk markdown export job, jobId={}, status={}, totalDocs={}, exportedDocs={}, failedDocs={}, pendingDocs={}, runningDocs={}",
                job.getJobId(), job.getStatus(), job.getTotalDocs(), job.getExportedDocs(), job.getFailedDocs(),
                job.getPendingDocs(), job.getRunningDocs());
        DingtalkMarkdownExportJobResponse response = new DingtalkMarkdownExportJobResponse();
        response.setJobId(job.getJobId());
        response.setStatus(job.getStatus());
        response.setWikiPath(job.getWikiPath());
        response.setWorkspaceName(job.getWorkspaceName());
        response.setFolderPath(fromJsonArray(job.getFolderPathJson()));
        response.setOutputDirectory(job.getOutputDirectory());
        response.setTotalDocs(job.getTotalDocs());
        response.setExportedDocs(job.getExportedDocs());
        response.setFailedDocs(job.getFailedDocs());
        response.setPendingDocs(job.getPendingDocs());
        response.setRunningDocs(job.getRunningDocs());
        response.setStartedAt(job.getStartedAt());
        response.setFinishedAt(job.getFinishedAt());
        response.setMessage(job.getMessage());
        return response;
    }

    private void runJob(String jobId) {
        DingtalkExportJob job = jobMapper.findByJobId(jobId);
        LocalDateTime startedAt = LocalDateTime.now();
        try {
            job.setStatus(DingtalkExportJobStatus.RUNNING);
            job.setStartedAt(startedAt);
            job.setUpdatedAt(startedAt);
            jobMapper.updateStatusAndCounts(job);
            log.info("Started DingTalk markdown export job, jobId={}, wikiPath={}, workspaceName={}, outputDirectory={}",
                    job.getJobId(), job.getWikiPath(), job.getWorkspaceName(), job.getOutputDirectory());

            var parsed = pathParser.parse(job.getWikiPath());
            log.debug("Parsed DingTalk wiki path for export job, jobId={}, workspaceName={}, folderPath={}",
                    jobId, parsed.workspaceName(), parsed.folderPath());
            var folder = pathResolver.resolve(job.getOperatorId(), parsed);
            var collected = documentCollector.collect(job.getOperatorId(), folder, job.getIncludeSubfolders());
            log.info("Collected DingTalk documents for export job, jobId={}, documentCount={}, includeSubfolders={}",
                    jobId, collected.size(), job.getIncludeSubfolders());
            List<DingtalkDocumentExportPlan> plan = incrementalPlanner.createPlan(job.getWorkspaceName(), collected);
            long pendingCount = plan.stream()
                    .filter(documentPlan -> documentPlan.status() == DingtalkExportDocumentStatus.PENDING)
                    .count();
            long skippedCount = plan.size() - pendingCount;
            log.info("Created DingTalk export plan, jobId={}, totalDocuments={}, pendingDocuments={}, skippedDocuments={}",
                    jobId, plan.size(), pendingCount, skippedCount);
            LocalDateTime now = LocalDateTime.now();
            List<DingtalkExportDocument> documents = plan.stream()
                    .map(documentPlan -> toDocument(jobId, documentPlan, now))
                    .toList();
            insertDocumentsInBatches(documents);

            job.setTotalDocs(documents.size());
            job.setPendingDocs((int) documents.stream()
                    .filter(document -> document.getStatus() == DingtalkExportDocumentStatus.PENDING)
                    .count());
            job.setMessage("Documents collected");
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateStatusAndCounts(job);

            taskScheduler.process(job.getOperatorId(), jobId, Path.of(job.getOutputDirectory()));
            failStaleActiveDocuments(job);
            updateSyncStateForSuccessfulDocuments(job);
            finishJob(job);
        } catch (Exception exception) {
            job.setStatus(DingtalkExportJobStatus.FAILED);
            job.setMessage(exception.getMessage());
            job.setFinishedAt(LocalDateTime.now());
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateStatusAndCounts(job);
            log.error("Failed DingTalk markdown export job, jobId={}, wikiPath={}, message={}",
                    jobId, job == null ? null : job.getWikiPath(), exception.getMessage(), exception);
        }
    }

    private void insertDocumentsInBatches(List<DingtalkExportDocument> documents) {
        for (int start = 0; start < documents.size(); start += DOCUMENT_INSERT_BATCH_SIZE) {
            int end = Math.min(start + DOCUMENT_INSERT_BATCH_SIZE, documents.size());
            documentMapper.batchInsert(documents.subList(start, end));
            log.debug("Inserted DingTalk export document batch, jobId={}, batchStart={}, batchEnd={}, batchSize={}",
                    documents.get(start).getJobId(), start, end, end - start);
        }
    }

    private DingtalkExportDocument toDocument(String jobId, DingtalkDocumentExportPlan plan, LocalDateTime now) {
        CollectedDingtalkDocument collectedDocument = plan.document();
        DingtalkExportDocument document = new DingtalkExportDocument();
        document.setJobId(jobId);
        document.setDentryUuid(collectedDocument.dentryUuid());
        document.setDocName(collectedDocument.name());
        document.setSourcePathJson(toJsonArray(collectedDocument.sourcePath()));
        document.setRemoteUpdatedAt(collectedDocument.remoteUpdatedAt());
        document.setRemoteVersion(collectedDocument.remoteVersion());
        document.setLocalPath(plan.localPath());
        document.setStatus(plan.status());
        document.setRetryCount(0);
        document.setMaxRetryCount(0);
        document.setCreatedAt(now);
        document.setUpdatedAt(now);
        return document;
    }

    private void updateSyncStateForSuccessfulDocuments(DingtalkExportJob job) {
        LocalDateTime now = LocalDateTime.now();
        int upserted = 0;
        for (DingtalkExportDocument document : documentMapper.findByJobId(job.getJobId())) {
            if (document.getStatus() != DingtalkExportDocumentStatus.SUCCESS) {
                continue;
            }
            DingtalkDocumentSyncState state = new DingtalkDocumentSyncState();
            state.setWorkspaceName(job.getWorkspaceName());
            state.setDentryUuid(document.getDentryUuid());
            state.setDocName(document.getDocName());
            state.setSourcePathJson(document.getSourcePathJson());
            state.setRemoteUpdatedAt(document.getRemoteUpdatedAt());
            state.setRemoteVersion(document.getRemoteVersion());
            state.setLocalPath(document.getLocalPath());
            state.setLastSuccessJobId(job.getJobId());
            state.setLastExportedAt(now);
            state.setCreatedAt(now);
            state.setUpdatedAt(now);
            syncStateMapper.upsert(state);
            upserted++;
        }
        log.debug("Updated DingTalk document sync states, jobId={}, upsertedCount={}", job.getJobId(), upserted);
    }

    private void finishJob(DingtalkExportJob job) {
        List<DingtalkExportDocument> documents = documentMapper.findByJobId(job.getJobId());
        int success = (int) documents.stream()
                .filter(document -> document.getStatus() == DingtalkExportDocumentStatus.SUCCESS)
                .count();
        int failed = (int) documents.stream()
                .filter(document -> document.getStatus() == DingtalkExportDocumentStatus.FAILED)
                .count();
        job.setExportedDocs(success);
        job.setFailedDocs(failed);
        job.setPendingDocs(0);
        job.setRunningDocs(0);
        job.setStatus(finalStatus(success, failed));
        job.setMessage("Export finished");
        job.setFinishedAt(LocalDateTime.now());
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.updateStatusAndCounts(job);
        log.info("Finished DingTalk markdown export job, jobId={}, status={}, totalDocs={}, exportedDocs={}, failedDocs={}",
                job.getJobId(), job.getStatus(), job.getTotalDocs(), job.getExportedDocs(), job.getFailedDocs());
    }

    private void failStaleActiveDocuments(DingtalkExportJob job) {
        LocalDateTime deadline = LocalDateTime.now().minusSeconds(properties.getJobTimeoutSeconds());
        for (DingtalkExportDocument document : documentMapper.findActiveDocumentsStartedBefore(job.getJobId(), deadline)) {
            LocalDateTime now = LocalDateTime.now();
            document.setStatus(DingtalkExportDocumentStatus.FAILED);
            document.setErrorCode(ErrorCode.DINGTALK_EXPORT_TIMEOUT.name());
            document.setErrorMessage("Export job timed out after " + properties.getJobTimeoutSeconds() + " seconds");
            document.setFinishedAt(now);
            document.setUpdatedAt(now);
            documentMapper.updateProgress(document);
        }
    }

    private DingtalkExportJobStatus finalStatus(int success, int failed) {
        if (failed == 0) {
            return DingtalkExportJobStatus.SUCCESS;
        }
        return success > 0 ? DingtalkExportJobStatus.PARTIAL_SUCCESS : DingtalkExportJobStatus.FAILED;
    }

    private String newJobId() {
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        return "exp_" + timestamp + "_" + suffix;
    }

    private String resolveOperatorId() {
        String operatorId = properties.getOperatorId();
        if (operatorId == null || operatorId.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "dingtalk.export.operator-id must be configured");
        }
        return operatorId.trim();
    }

    private String toJsonArray(List<String> values) {
        try {
            return objectMapper.writeValueAsString(values);
        } catch (JsonProcessingException exception) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "Failed to serialize folder path");
        }
    }

    private List<String> fromJsonArray(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(value, STRING_LIST);
        } catch (JsonProcessingException exception) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "Failed to parse folder path");
        }
    }
}

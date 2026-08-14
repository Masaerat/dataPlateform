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
import com.example.dataplatform.dingtalk.domain.internal.PublishedDocumentCache;
import com.example.dataplatform.common.util.SafePathUtil;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportCreateResponse;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportJobResponse;
import com.example.dataplatform.dingtalk.service.cache.ImmutableDocumentCachePublisher;
import com.example.dataplatform.dingtalk.service.cache.ReadableDocumentSnapshotPublisher;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * 钉钉知识库 Markdown 导出任务的编排服务实现。
 */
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
    private final ImmutableDocumentCachePublisher cachePublisher;
    private final ReadableDocumentSnapshotPublisher readableSnapshotPublisher;
    private final Executor executor;
    private final ObjectMapper objectMapper;
    private final DingtalkExportProperties properties;

    /**
     * 创建 DingtalkMarkdownExportServiceImpl 实例并注入所需依赖。
     */
    public DingtalkMarkdownExportServiceImpl(DingtalkExportJobMapper jobMapper,
                                             DingtalkExportDocumentMapper documentMapper,
                                             WikiPathParser pathParser,
                                             DingtalkWikiPathResolver pathResolver,
                                             DingtalkDocumentCollector documentCollector,
                                             DingtalkDocumentTaskScheduler taskScheduler,
                                             DingtalkDocumentIncrementalPlanner incrementalPlanner,
                                             DingtalkDocumentSyncStateMapper syncStateMapper,
                                             ImmutableDocumentCachePublisher cachePublisher,
                                             ReadableDocumentSnapshotPublisher readableSnapshotPublisher,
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
        this.cachePublisher = cachePublisher;
        this.readableSnapshotPublisher = readableSnapshotPublisher;
        this.executor = executor;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    /**
     * 创建任务并触发异步处理流程。
     */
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

    /**
     * 查询任务状态或调用 GET API。
     */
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
        response.setErrorCode(job.getErrorCode());
        response.setMessage(job.getMessage());
        return response;
    }

    /**
     * 执行钉钉导出任务的采集、计划、调度和收尾流程。
     */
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
            Path cacheRoot = Path.of(job.getOutputDirectory()).resolve("cache");
            List<DingtalkDocumentExportPlan> plan = incrementalPlanner.createPlan(
                    job.getWorkspaceName(), cacheRoot, collected);
            long pendingCount = plan.stream()
                    .filter(documentPlan -> documentPlan.status() == DingtalkExportDocumentStatus.PENDING)
                    .count();
            long cachedCount = plan.stream()
                    .filter(documentPlan -> documentPlan.status() == DingtalkExportDocumentStatus.SKIPPED)
                    .count();
            long excludedCount = plan.stream()
                    .filter(documentPlan -> documentPlan.status() == DingtalkExportDocumentStatus.EXCLUDED)
                    .count();
            log.info("Created DingTalk export plan, jobId={}, totalDocuments={}, "
                            + "pendingDocuments={}, cachedDocuments={}, excludedDocuments={}",
                    jobId, plan.size(), pendingCount, cachedCount, excludedCount);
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
            publishSuccessfulDocumentsAndUpdateSyncState(job);
            readableSnapshotPublisher.publish(job, documentMapper.findByJobId(job.getJobId()));
            finishJob(job);
        } catch (Exception exception) {
            job.setStatus(DingtalkExportJobStatus.FAILED);
            job.setErrorCode(exception instanceof BusinessException businessException
                    ? businessException.getErrorCode().name()
                    : null);
            job.setMessage(exception.getMessage());
            job.setFinishedAt(LocalDateTime.now());
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateStatusAndCounts(job);
            log.error("Failed DingTalk markdown export job, jobId={}, wikiPath={}, message={}",
                    jobId, job == null ? null : job.getWikiPath(), exception.getMessage(), exception);
        }
    }

    /**
     * 分批写入导出文档明细，避免单次批量过大。
     */
    private void insertDocumentsInBatches(List<DingtalkExportDocument> documents) {
        for (int start = 0; start < documents.size(); start += DOCUMENT_INSERT_BATCH_SIZE) {
            int end = Math.min(start + DOCUMENT_INSERT_BATCH_SIZE, documents.size());
            documentMapper.batchInsert(documents.subList(start, end));
            log.debug("Inserted DingTalk export document batch, jobId={}, batchStart={}, batchEnd={}, batchSize={}",
                    documents.get(start).getJobId(), start, end, end - start);
        }
    }

    /**
     * 将增量导出计划转换为导出文档明细记录。
     */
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

    /**
     * 把成功导出的文档写入同步状态表。
     */
    private void publishSuccessfulDocumentsAndUpdateSyncState(DingtalkExportJob job) {
        LocalDateTime now = LocalDateTime.now();
        int upserted = 0;
        for (DingtalkExportDocument document : documentMapper.findByJobId(job.getJobId())) {
            if (document.getStatus() != DingtalkExportDocumentStatus.SUCCESS) {
                continue;
            }
            try {
                PublishedDocumentCache published = cachePublisher.publish(
                        Path.of(document.getLocalPath()),
                        Path.of(job.getOutputDirectory()).resolve("cache"),
                        job.getWorkspaceName(),
                        document.getDentryUuid(),
                        document.getRemoteVersion(),
                        document.getRemoteUpdatedAt());
                document.setLocalPath(published.path().toString());
                document.setUpdatedAt(now);
                documentMapper.updateProgress(document);

                DingtalkDocumentSyncState state = toSyncState(job, document, now);
                upserted += syncStateMapper.updateIfNotOlder(state);
            } catch (Exception exception) {
                document.setStatus(DingtalkExportDocumentStatus.FAILED);
                document.setErrorCode(exception instanceof BusinessException businessException
                        ? businessException.getErrorCode().name()
                        : ErrorCode.LOCAL_OUTPUT_WRITE_FAILED.name());
                document.setErrorMessage(exception.getMessage() == null ? exception.toString() : exception.getMessage());
                document.setFinishedAt(now);
                document.setUpdatedAt(now);
                documentMapper.updateProgress(document);
                log.error("Failed to publish DingTalk document cache, jobId={}, dentryUuid={}, message={}",
                        job.getJobId(), document.getDentryUuid(), document.getErrorMessage(), exception);
            }
        }
        log.debug("Updated DingTalk document sync states, jobId={}, upsertedCount={}", job.getJobId(), upserted);
    }

    private DingtalkDocumentSyncState toSyncState(DingtalkExportJob job,
                                                   DingtalkExportDocument document,
                                                   LocalDateTime now) {
        DingtalkDocumentSyncState state = new DingtalkDocumentSyncState();
        state.setWorkspaceName(job.getWorkspaceName());
        state.setDentryUuid(document.getDentryUuid());
        state.setDocName(document.getDocName());
        state.setSourcePathJson(document.getSourcePathJson());
        state.setRemoteUpdatedAt(document.getRemoteUpdatedAt() == null
                ? null
                : document.getRemoteUpdatedAt().truncatedTo(ChronoUnit.SECONDS));
        state.setRemoteVersion(document.getRemoteVersion());
        state.setLocalPath(document.getLocalPath());
        state.setLastSuccessJobId(job.getJobId());
        state.setLastExportedAt(now);
        state.setCreatedAt(now);
        state.setUpdatedAt(now);
        return state;
    }

    /**
     * 统计文档结果并结束导出任务。
     */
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

    /**
     * 将超过任务超时时间仍处于活跃状态的文档标记为失败。
     */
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

    /**
     * 根据成功和失败数量计算任务最终状态。
     */
    private DingtalkExportJobStatus finalStatus(int success, int failed) {
        if (failed == 0) {
            return DingtalkExportJobStatus.SUCCESS;
        }
        return success > 0 ? DingtalkExportJobStatus.PARTIAL_SUCCESS : DingtalkExportJobStatus.FAILED;
    }

    /**
     * 生成钉钉导出任务 ID。
     */
    private String newJobId() {
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        return "exp_" + timestamp + "_" + suffix;
    }

    /**
     * 读取并校验钉钉操作者 ID 配置。
     */
    private String resolveOperatorId() {
        String operatorId = properties.getOperatorId();
        if (operatorId == null || operatorId.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "dingtalk.export.operator-id must be configured");
        }
        return operatorId.trim();
    }

    /**
     * 将路径片段列表序列化为 JSON 数组字符串。
     */
    private String toJsonArray(List<String> values) {
        try {
            return objectMapper.writeValueAsString(values);
        } catch (JsonProcessingException exception) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "Failed to serialize folder path");
        }
    }

    /**
     * 将 JSON 数组字符串转换为路径片段列表。
     */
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

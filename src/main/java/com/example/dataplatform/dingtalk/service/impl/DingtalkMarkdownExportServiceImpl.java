package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.dingtalk.domain.dto.DingtalkMarkdownExportCreateRequest;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportJob;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportJobMapper;
import com.example.dataplatform.dingtalk.service.DingtalkMarkdownExportService;
import com.example.dataplatform.dingtalk.domain.internal.CollectedDingtalkDocument;
import com.example.dataplatform.common.util.SafePathUtil;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportCreateResponse;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportJobResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@Service
public class DingtalkMarkdownExportServiceImpl implements DingtalkMarkdownExportService {
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final DingtalkExportJobMapper jobMapper;
    private final DingtalkExportDocumentMapper documentMapper;
    private final WikiPathParser pathParser;
    private final DingtalkWikiPathResolver pathResolver;
    private final DingtalkDocumentCollector documentCollector;
    private final DingtalkDocumentTaskScheduler taskScheduler;
    private final Executor executor;
    private final ObjectMapper objectMapper;
    private final DingtalkExportProperties properties;

    public DingtalkMarkdownExportServiceImpl(DingtalkExportJobMapper jobMapper,
                                             DingtalkExportDocumentMapper documentMapper,
                                             WikiPathParser pathParser,
                                             DingtalkWikiPathResolver pathResolver,
                                             DingtalkDocumentCollector documentCollector,
                                             DingtalkDocumentTaskScheduler taskScheduler,
                                             @Qualifier("dingtalkExportExecutor") Executor executor,
                                             ObjectMapper objectMapper,
                                             DingtalkExportProperties properties) {
        this.jobMapper = jobMapper;
        this.documentMapper = documentMapper;
        this.pathParser = pathParser;
        this.pathResolver = pathResolver;
        this.documentCollector = documentCollector;
        this.taskScheduler = taskScheduler;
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

        CompletableFuture.runAsync(() -> runJob(jobId), executor);
        return new DingtalkMarkdownExportCreateResponse(jobId, DingtalkExportJobStatus.PENDING);
    }

    @Override
    public DingtalkMarkdownExportJobResponse get(String jobId) {
        DingtalkExportJob job = jobMapper.findByJobId(jobId);
        if (job == null) {
            throw new BusinessException(ErrorCode.EXPORT_JOB_NOT_FOUND, "Export job not found: " + jobId);
        }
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

            var parsed = pathParser.parse(job.getWikiPath());
            var folder = pathResolver.resolve(job.getOperatorId(), parsed);
            var collected = documentCollector.collect(job.getOperatorId(), folder, job.getIncludeSubfolders());
            LocalDateTime now = LocalDateTime.now();
            List<DingtalkExportDocument> documents = collected.stream()
                    .map(document -> toPendingDocument(jobId, document, now))
                    .toList();
            if (!documents.isEmpty()) {
                documentMapper.batchInsert(documents);
            }

            job.setTotalDocs(documents.size());
            job.setPendingDocs(documents.size());
            job.setMessage("Documents collected");
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateStatusAndCounts(job);

            taskScheduler.process(job.getOperatorId(), jobId, Path.of(job.getOutputDirectory()));
            finishJob(job);
        } catch (Exception exception) {
            job.setStatus(DingtalkExportJobStatus.FAILED);
            job.setMessage(exception.getMessage());
            job.setFinishedAt(LocalDateTime.now());
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateStatusAndCounts(job);
        }
    }

    private DingtalkExportDocument toPendingDocument(String jobId, CollectedDingtalkDocument collectedDocument,
                                                    LocalDateTime now) {
        DingtalkExportDocument document = new DingtalkExportDocument();
        document.setJobId(jobId);
        document.setDentryUuid(collectedDocument.dentryUuid());
        document.setDocName(collectedDocument.name());
        document.setSourcePathJson(toJsonArray(collectedDocument.sourcePath()));
        document.setStatus(DingtalkExportDocumentStatus.PENDING);
        document.setRetryCount(0);
        document.setMaxRetryCount(0);
        document.setCreatedAt(now);
        document.setUpdatedAt(now);
        return document;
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

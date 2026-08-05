package com.example.dataplatform.documentdelivery.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DocumentDeliveryProperties;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.dingtalk.domain.dto.DingtalkMarkdownExportCreateRequest;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportJobResponse;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import com.example.dataplatform.dingtalk.service.DingtalkMarkdownExportService;
import com.example.dataplatform.documentdelivery.domain.dto.DocumentDeliveryCreateRequest;
import com.example.dataplatform.documentdelivery.domain.entity.DocumentDeliveryJob;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentDeliveryStatus;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentRefreshPolicy;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;
import com.example.dataplatform.documentdelivery.domain.internal.DocumentDeliveryDownload;
import com.example.dataplatform.documentdelivery.domain.internal.DocumentPackageResult;
import com.example.dataplatform.documentdelivery.domain.vo.DocumentDeliveryCreateResponse;
import com.example.dataplatform.documentdelivery.domain.vo.DocumentDeliveryJobResponse;
import com.example.dataplatform.documentdelivery.idempotency.DocumentDeliveryRequestFingerprint;
import com.example.dataplatform.documentdelivery.mapper.DocumentDeliveryJobMapper;
import com.example.dataplatform.documentdelivery.security.ClientRequestContext;
import com.example.dataplatform.documentdelivery.security.DocumentDeliveryClientPathMapper;
import com.example.dataplatform.documentdelivery.service.DocumentDeliveryService;
import com.example.dataplatform.documentdelivery.service.DocumentPackageService;
import com.example.dataplatform.documentdelivery.service.DocumentPathResolveService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;

/**
 * 文档交付任务的创建、异步执行、打包和下载编排实现。
 */
@Slf4j
@Service
public class DocumentDeliveryServiceImpl implements DocumentDeliveryService {
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;
    private static final Pattern IDEMPOTENCY_KEY_PATTERN = Pattern.compile("[A-Za-z0-9._:-]+");
    private static final List<DingtalkExportDocumentStatus> PACKAGEABLE_STATUSES = List.of(
            DingtalkExportDocumentStatus.SUCCESS,
            DingtalkExportDocumentStatus.SKIPPED
    );
    private static final List<DingtalkExportDocumentStatus> FAILED_STATUSES = List.of(DingtalkExportDocumentStatus.FAILED);

    private final DocumentDeliveryJobMapper deliveryJobMapper;
    private final DocumentPathResolveService pathResolveService;
    private final DingtalkMarkdownExportService exportService;
    private final DingtalkExportDocumentMapper exportDocumentMapper;
    private final DocumentPackageService packageService;
    private final Executor executor;
    private final DingtalkExportProperties properties;
    private final ClientRequestContext clientContext;
    private final DocumentDeliveryClientPathMapper clientPathMapper;
    private final DocumentDeliveryRequestFingerprint requestFingerprint;
    private final DocumentDeliveryProperties documentDeliveryProperties;

    /**
     * 创建 DocumentDeliveryServiceImpl 实例并注入所需依赖。
     */
    public DocumentDeliveryServiceImpl(DocumentDeliveryJobMapper deliveryJobMapper,
                                       DocumentPathResolveService pathResolveService,
                                       DingtalkMarkdownExportService exportService,
                                       DingtalkExportDocumentMapper exportDocumentMapper,
                                       DocumentPackageService packageService,
                                       @Qualifier("documentDeliveryExecutor") Executor executor,
                                       DingtalkExportProperties properties,
                                       ClientRequestContext clientContext,
                                       DocumentDeliveryClientPathMapper clientPathMapper,
                                       DocumentDeliveryRequestFingerprint requestFingerprint) {
        this(deliveryJobMapper, pathResolveService, exportService, exportDocumentMapper, packageService, executor,
                properties, clientContext, clientPathMapper, requestFingerprint, new DocumentDeliveryProperties());
    }

    @Autowired
    public DocumentDeliveryServiceImpl(DocumentDeliveryJobMapper deliveryJobMapper,
                                       DocumentPathResolveService pathResolveService,
                                       DingtalkMarkdownExportService exportService,
                                       DingtalkExportDocumentMapper exportDocumentMapper,
                                       DocumentPackageService packageService,
                                       @Qualifier("documentDeliveryExecutor") Executor executor,
                                       DingtalkExportProperties properties,
                                       ClientRequestContext clientContext,
                                       DocumentDeliveryClientPathMapper clientPathMapper,
                                       DocumentDeliveryRequestFingerprint requestFingerprint,
                                       DocumentDeliveryProperties documentDeliveryProperties) {
        this.deliveryJobMapper = deliveryJobMapper;
        this.pathResolveService = pathResolveService;
        this.exportService = exportService;
        this.exportDocumentMapper = exportDocumentMapper;
        this.packageService = packageService;
        this.executor = executor;
        this.properties = properties;
        this.clientContext = clientContext;
        this.clientPathMapper = clientPathMapper;
        this.requestFingerprint = requestFingerprint;
        this.documentDeliveryProperties = documentDeliveryProperties;
    }

    /**
     * 创建任务并触发异步处理流程。
     */
    @Override
    public DocumentDeliveryCreateResponse create(String idempotencyKey, DocumentDeliveryCreateRequest request) {
        String clientId = clientContext.requireClientId();
        String normalizedIdempotencyKey = validateIdempotencyKey(idempotencyKey);
        validateAllowedPath(
                request.getPath(),
                clientPathMapper.findAllowedPathPrefixesByClientId(clientId));
        DocumentRefreshPolicy refreshPolicy = request.getRefreshPolicy() == null
                ? DocumentRefreshPolicy.REFRESH_IF_STALE
                : request.getRefreshPolicy();
        if (refreshPolicy != DocumentRefreshPolicy.REFRESH_IF_STALE) {
            throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED,
                    "当前版本仅支持 REFRESH_IF_STALE");
        }
        String fingerprint = requestFingerprint.fingerprint(request);
        DocumentDeliveryJob existing = deliveryJobMapper.findByClientIdAndIdempotencyKey(
                clientId, normalizedIdempotencyKey);
        if (existing != null) {
            return reuseExisting(existing, fingerprint);
        }
        LocalDateTime now = LocalDateTime.now();
        DocumentDeliveryJob job = new DocumentDeliveryJob();
        job.setDeliveryId(newDeliveryId());
        job.setClientId(clientId);
        job.setIdempotencyKey(normalizedIdempotencyKey);
        job.setRequestFingerprint(fingerprint);
        job.setSourceType(DocumentSourceType.DINGTALK_WIKI);
        job.setSourcePath(request.getPath());
        job.setIncludeSubfolders(request.getIncludeSubfolders() == null || request.getIncludeSubfolders());
        job.setRefreshPolicy(refreshPolicy);
        job.setStatus(DocumentDeliveryStatus.PENDING);
        job.setTotalDocs(0);
        job.setExportedDocs(0);
        job.setFailedDocs(0);
        job.setMessage("文档交付任务已创建。");
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        try {
            deliveryJobMapper.insert(job);
        } catch (DuplicateKeyException exception) {
            DocumentDeliveryJob concurrentWinner = deliveryJobMapper.findByClientIdAndIdempotencyKey(
                    clientId, normalizedIdempotencyKey);
            if (concurrentWinner == null) {
                throw exception;
            }
            return reuseExisting(concurrentWinner, fingerprint);
        }

        try {
            CompletableFuture.runAsync(() -> runDelivery(job), executor);
        } catch (RejectedExecutionException exception) {
            String message = "文档交付服务当前繁忙，请稍后重试。";
            fail(job, ErrorCode.DOCUMENT_DELIVERY_BUSY, message);
            throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_BUSY, message);
        }
        return toCreateResponse(job);
    }

    /**
     * 查询任务状态或调用 GET API。
     */
    @Override
    public DocumentDeliveryJobResponse get(String deliveryId) {
        DocumentDeliveryJob job = requireJob(deliveryId);
        return toResponse(job);
    }

    /**
     * 返回已生成的文档交付 ZIP 下载响应。
     */
    @Override
    public DocumentDeliveryDownload download(String deliveryId) {
        DocumentDeliveryJob job = requireJob(deliveryId);
        if (job.getStatus() == DocumentDeliveryStatus.EXPIRED
                || (job.getExpiresAt() != null && !job.getExpiresAt().isAfter(LocalDateTime.now()))) {
            throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_EXPIRED, "文档交付包已过期。");
        }
        if (job.getStatus() != DocumentDeliveryStatus.SUCCESS) {
            throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_NOT_READY, "文档交付包尚未准备完成。");
        }
        if (job.getPackagePath() == null || job.getPackagePath().isBlank()) {
            throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_PACKAGE_NOT_FOUND, "文档交付包路径不存在。");
        }
        Path packagePath = Path.of(job.getPackagePath());
        if (!Files.exists(packagePath)) {
            throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_PACKAGE_NOT_FOUND, "文档交付包文件不存在。");
        }
        return new DocumentDeliveryDownload(packagePath, packagePath.getFileName().toString(), job.getPackageSizeBytes());
    }

    /**
     * 执行文档交付的解析、导出、打包完整流程。
     */
    private void runDelivery(DocumentDeliveryJob job) {
        try {
            mark(job, DocumentDeliveryStatus.RESOLVING, "正在解析文档路径。");
            pathResolveService.resolve(job.getSourcePath());

            mark(job, DocumentDeliveryStatus.EXPORTING, "正在导出文档。");
            var exportResponse = exportService.create(toExportRequest(job));
            job.setExportJobId(exportResponse.getJobId());
            job.setUpdatedAt(LocalDateTime.now());
            deliveryJobMapper.update(job);

            DingtalkMarkdownExportJobResponse exportJob = waitForExport(exportResponse.getJobId());
            job.setTotalDocs(valueOrZero(exportJob.getTotalDocs()));
            if (exportJob.getStatus() == DingtalkExportJobStatus.FAILED
                    && ErrorCode.DOCUMENT_DELIVERY_LIMIT_EXCEEDED.name().equals(exportJob.getErrorCode())) {
                fail(job, ErrorCode.DOCUMENT_DELIVERY_LIMIT_EXCEEDED, exportJob.getMessage());
                return;
            }

            List<DingtalkExportDocument> packageableDocuments =
                    exportDocumentMapper.findByJobIdAndStatuses(exportResponse.getJobId(), PACKAGEABLE_STATUSES);
            List<DingtalkExportDocument> failedDocuments =
                    exportDocumentMapper.findByJobIdAndStatuses(exportResponse.getJobId(), FAILED_STATUSES);
            if (packageableDocuments.isEmpty()) {
                fail(job, ErrorCode.DOCUMENT_DELIVERY_EXPORT_FAILED,
                        "没有可打包的成功文档。");
                return;
            }

            mark(job, DocumentDeliveryStatus.PACKAGING, "正在生成文档交付包。");
            DocumentPackageResult packageResult = packageService.packageExport(
                    job.getDeliveryId(),
                    exportJob.getOutputDirectory(),
                    packageableDocuments,
                    failedDocuments
            );
            job.setPackagePath(packageResult.packagePath().toString());
            job.setPackageSizeBytes(packageResult.packageSizeBytes());
            job.setExportedDocs(packageResult.packagedDocs());
            job.setFailedDocs(packageResult.failedDocs());
            job.setStatus(DocumentDeliveryStatus.SUCCESS);
            job.setMessage(successMessage(packageResult));
            LocalDateTime finishedAt = LocalDateTime.now();
            job.setFinishedAt(finishedAt);
            job.setExpiresAt(finishedAt.plusHours(documentDeliveryProperties.getPackageRetentionHours()));
            job.setUpdatedAt(finishedAt);
            deliveryJobMapper.update(job);
        } catch (Exception exception) {
            fail(job, exception);
        }
    }

    /**
     * 把文档交付任务转换为钉钉 Markdown 导出请求。
     */
    private DingtalkMarkdownExportCreateRequest toExportRequest(DocumentDeliveryJob job) {
        DingtalkMarkdownExportCreateRequest request = new DingtalkMarkdownExportCreateRequest();
        request.setWikiPath(job.getSourcePath());
        request.setIncludeSubfolders(job.getIncludeSubfolders());
        request.setOutputDirectory(resolveOutputDirectory());
        return request;
    }

    /**
     * 等待关联的钉钉导出任务结束。
     */
    private DingtalkMarkdownExportJobResponse waitForExport(String exportJobId) throws InterruptedException {
        long deadline = System.currentTimeMillis() + properties.getJobTimeoutSeconds() * 1000L;
        while (true) {
            DingtalkMarkdownExportJobResponse exportJob = exportService.get(exportJobId);
            if (isTerminal(exportJob.getStatus())) {
                return exportJob;
            }
            if (System.currentTimeMillis() > deadline) {
                throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_EXPORT_FAILED,
                        "等待导出任务完成超时。");
            }
            Thread.sleep(Math.max(1, properties.getExportPollIntervalSeconds()) * 1000L);
        }
    }

    /**
     * 判断导出任务状态是否已经结束。
     */
    private boolean isTerminal(DingtalkExportJobStatus status) {
        return status == DingtalkExportJobStatus.SUCCESS
                || status == DingtalkExportJobStatus.PARTIAL_SUCCESS
                || status == DingtalkExportJobStatus.FAILED;
    }

    /**
     * 更新文档交付任务的阶段状态和提示消息。
     */
    private void mark(DocumentDeliveryJob job, DocumentDeliveryStatus status, String message) {
        LocalDateTime now = LocalDateTime.now();
        if (job.getStartedAt() == null) {
            job.setStartedAt(now);
        }
        job.setStatus(status);
        job.setMessage(message);
        job.setUpdatedAt(now);
        deliveryJobMapper.update(job);
    }

    /**
     * 将任务标记为失败并记录错误信息。
     */
    private void fail(DocumentDeliveryJob job, Exception exception) {
        if (exception instanceof BusinessException businessException) {
            fail(job, deliveryErrorCode(businessException.getErrorCode()), businessException.getMessage());
            return;
        }
        fail(job, ErrorCode.DOCUMENT_DELIVERY_EXPORT_FAILED, exception.getMessage());
    }

    private ErrorCode deliveryErrorCode(ErrorCode errorCode) {
        if (errorCode == ErrorCode.DINGTALK_WORKSPACE_NOT_FOUND || errorCode == ErrorCode.DINGTALK_NODE_NOT_FOUND) {
            return ErrorCode.DOCUMENT_DELIVERY_PATH_NOT_FOUND;
        }
        return errorCode;
    }

    /**
     * 将任务标记为失败并记录错误信息。
     */
    private void fail(DocumentDeliveryJob job, ErrorCode errorCode, String message) {
        job.setStatus(DocumentDeliveryStatus.FAILED);
        job.setErrorCode(errorCode.name());
        job.setErrorMessage(message);
        job.setMessage(message);
        job.setFinishedAt(LocalDateTime.now());
        job.setUpdatedAt(LocalDateTime.now());
        deliveryJobMapper.update(job);
        log.warn("Document delivery job failed, deliveryId={}, errorCode={}, message={}",
                job.getDeliveryId(), errorCode, message);
    }

    private String validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "Idempotency-Key 请求头不能为空");
        }
        String normalized = idempotencyKey.trim();
        if (normalized.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new BusinessException(ErrorCode.PARAM_ERROR,
                    "Idempotency-Key 请求头长度不能超过 " + MAX_IDEMPOTENCY_KEY_LENGTH + " 个字符");
        }
        if (!IDEMPOTENCY_KEY_PATTERN.matcher(normalized).matches()) {
            throw new BusinessException(ErrorCode.PARAM_ERROR,
                    "Idempotency-Key 只能包含英文字母、数字、点、下划线、冒号和连字符");
        }
        return normalized.toLowerCase(Locale.ROOT);
    }

    private DocumentDeliveryCreateResponse reuseExisting(DocumentDeliveryJob existing, String fingerprint) {
        if (!Objects.equals(existing.getRequestFingerprint(), fingerprint)) {
            throw new BusinessException(
                    ErrorCode.DOCUMENT_DELIVERY_IDEMPOTENCY_CONFLICT,
                    "相同 Idempotency-Key 已用于不同的文档交付请求");
        }
        return toCreateResponse(existing);
    }

    private DocumentDeliveryCreateResponse toCreateResponse(DocumentDeliveryJob job) {
        return new DocumentDeliveryCreateResponse(
                job.getDeliveryId(),
                job.getStatus(),
                job.getSourcePath(),
                job.getSourceType(),
                job.getStatus() == DocumentDeliveryStatus.SUCCESS
                        ? "/api/document-deliveries/" + job.getDeliveryId() + "/download"
                        : null,
                job.getMessage()
        );
    }

    /**
     * 查询文档交付任务，不存在时抛出业务异常。
     */
    private DocumentDeliveryJob requireJob(String deliveryId) {
        String clientId = clientContext.requireClientId();
        DocumentDeliveryJob job = deliveryJobMapper.findByDeliveryIdAndClientId(deliveryId, clientId);
        if (job == null) {
            throw new BusinessException(
                    ErrorCode.DOCUMENT_DELIVERY_NOT_FOUND,
                    "Document delivery job not found: " + deliveryId);
        }
        return job;
    }

    private void validateAllowedPath(String requestedPath, List<String> allowedPathPrefixes) {
        List<String> requestedSegments = normalizedSegments(requestedPath);
        List<List<String>> allowedPaths = allowedPathPrefixes == null
                ? List.of()
                : allowedPathPrefixes.stream().map(this::normalizedSegments).toList();
        boolean allowed = allowedPaths.stream()
                .filter(allowedSegments -> !allowedSegments.isEmpty())
                .anyMatch(allowedSegments -> requestedSegments.size() >= allowedSegments.size()
                        && requestedSegments.subList(0, allowedSegments.size()).equals(allowedSegments));
        if (!allowed) {
            throw new BusinessException(
                    ErrorCode.DOCUMENT_DELIVERY_PATH_FORBIDDEN,
                    "当前客户端无权访问该文档路径。");
        }
    }

    private List<String> normalizedSegments(String path) {
        if (path == null) {
            return List.of();
        }
        List<String> segments = Arrays.stream(path.replace('\\', '/').split("/"))
                .map(String::trim)
                .filter(segment -> !segment.isEmpty())
                .toList();
        if (segments.stream().anyMatch(segment -> segment.equals(".") || segment.equals(".."))) {
            throw new BusinessException(
                    ErrorCode.DOCUMENT_DELIVERY_PATH_FORBIDDEN,
                    "当前客户端无权访问该文档路径。");
        }
        return segments;
    }

    /**
     * 将持久化任务记录转换为接口响应对象。
     */
    private DocumentDeliveryJobResponse toResponse(DocumentDeliveryJob job) {
        DocumentDeliveryJobResponse response = new DocumentDeliveryJobResponse();
        response.setDeliveryId(job.getDeliveryId());
        response.setStatus(job.getStatus());
        response.setPath(job.getSourcePath());
        response.setSourceType(job.getSourceType());
        response.setPackageSizeBytes(job.getPackageSizeBytes());
        response.setDownloadUrl(job.getStatus() == DocumentDeliveryStatus.SUCCESS
                ? "/api/document-deliveries/" + job.getDeliveryId() + "/download"
                : null);
        response.setTotalDocs(job.getTotalDocs());
        response.setExportedDocs(job.getExportedDocs());
        response.setFailedDocs(job.getFailedDocs());
        response.setStartedAt(job.getStartedAt());
        response.setFinishedAt(job.getFinishedAt());
        response.setExpiresAt(job.getExpiresAt());
        response.setMessage(job.getMessage());
        response.setErrorCode(job.getErrorCode());
        response.setErrorMessage(job.getErrorMessage());
        return response;
    }

    /**
     * 读取并校验文档交付输出目录配置。
     */
    private String resolveOutputDirectory() {
        String outputDirectory = properties.getDeliveryOutputDirectory();
        if (outputDirectory == null || outputDirectory.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "dingtalk.export.delivery-output-directory must be configured");
        }
        return outputDirectory.trim();
    }

    /**
     * 将可能为空的数量转换为零。
     */
    private int valueOrZero(Integer value) {
        return value == null ? 0 : value;
    }

    /**
     * 生成文档交付成功后的用户提示消息。
     */
    private String successMessage(DocumentPackageResult result) {
        return "交付包已生成，包含 " + result.packagedDocs()
                + " 个成功文档，" + result.failedDocs() + " 个文档导出失败。";
    }

    /**
     * 生成文档交付任务 ID。
     */
    private String newDeliveryId() {
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        return "del_" + timestamp + "_" + suffix;
    }
}

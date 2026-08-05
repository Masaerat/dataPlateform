package com.example.dataplatform.documentdelivery.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.config.DocumentDeliveryProperties;
import com.example.dataplatform.dingtalk.domain.dto.DingtalkMarkdownExportCreateRequest;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportCreateResponse;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportJobResponse;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import com.example.dataplatform.dingtalk.service.DingtalkMarkdownExportService;
import com.example.dataplatform.documentdelivery.domain.dto.DocumentDeliveryCreateRequest;
import com.example.dataplatform.documentdelivery.domain.entity.DocumentDeliveryJob;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentDeliveryStatus;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentRefreshPolicy;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;
import com.example.dataplatform.documentdelivery.domain.internal.DocumentPackageResult;
import com.example.dataplatform.documentdelivery.domain.vo.DocumentDeliveryCreateResponse;
import com.example.dataplatform.documentdelivery.idempotency.DocumentDeliveryRequestFingerprint;
import com.example.dataplatform.documentdelivery.mapper.DocumentDeliveryJobMapper;
import com.example.dataplatform.documentdelivery.security.ClientRequestContext;
import com.example.dataplatform.documentdelivery.security.DocumentDeliveryClientPathMapper;
import com.example.dataplatform.documentdelivery.service.DocumentPackageService;
import com.example.dataplatform.documentdelivery.service.DocumentPathResolveService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DuplicateKeyException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DocumentDeliveryServiceImplTests {
    private final InMemoryDeliveryJobMapper deliveryJobMapper = new InMemoryDeliveryJobMapper();
    private final DocumentPathResolveService pathResolveService = mock(DocumentPathResolveService.class);
    private final DingtalkMarkdownExportService exportService = mock(DingtalkMarkdownExportService.class);
    private final DingtalkExportDocumentMapper exportDocumentMapper = mock(DingtalkExportDocumentMapper.class);
    private final DocumentPackageService packageService = mock(DocumentPackageService.class);
    private final ClientRequestContext clientContext = mock(ClientRequestContext.class);
    private final DocumentDeliveryClientPathMapper clientPathMapper = mock(DocumentDeliveryClientPathMapper.class);
    private final DingtalkExportProperties properties = new DingtalkExportProperties();
    private final DocumentDeliveryProperties documentDeliveryProperties = new DocumentDeliveryProperties();
    private final Executor directExecutor = Runnable::run;
    private final DocumentDeliveryServiceImpl service = new DocumentDeliveryServiceImpl(
            deliveryJobMapper,
            pathResolveService,
            exportService,
            exportDocumentMapper,
            packageService,
            directExecutor,
            properties,
            clientContext,
            clientPathMapper,
            new DocumentDeliveryRequestFingerprint(),
            documentDeliveryProperties
    );

    DocumentDeliveryServiceImplTests() {
        when(clientContext.requireClientId()).thenReturn("system-a");
        when(clientPathMapper.findAllowedPathPrefixesByClientId("system-a")).thenReturn(List.of("知识库"));
    }

    @Test
    void createsDeliveryJobAndRunsWorkflowToSuccess() {
        properties.setDeliveryOutputDirectory("E:/exports/dingtalk-delivery");
        DocumentDeliveryCreateRequest request = new DocumentDeliveryCreateRequest();
        request.setPath("知识库/目录A");
        request.setIncludeSubfolders(true);
        request.setRefreshPolicy(DocumentRefreshPolicy.REFRESH_IF_STALE);

        when(exportService.create(any(DingtalkMarkdownExportCreateRequest.class)))
                .thenReturn(new DingtalkMarkdownExportCreateResponse("exp_001", DingtalkExportJobStatus.PENDING));
        DingtalkMarkdownExportJobResponse exportJob = new DingtalkMarkdownExportJobResponse();
        exportJob.setJobId("exp_001");
        exportJob.setStatus(DingtalkExportJobStatus.SUCCESS);
        exportJob.setOutputDirectory("E:/exports/dingtalk-delivery");
        exportJob.setTotalDocs(2);
        exportJob.setExportedDocs(2);
        exportJob.setFailedDocs(0);
        when(exportService.get("exp_001")).thenReturn(exportJob);

        DingtalkExportDocument documentA = new DingtalkExportDocument();
        documentA.setDocName("文档A");
        documentA.setLocalPath("E:/exports/dingtalk-delivery/目录A/文档A");
        DingtalkExportDocument documentB = new DingtalkExportDocument();
        documentB.setDocName("文档B");
        documentB.setLocalPath("E:/exports/dingtalk-delivery/目录A/文档B");
        when(exportDocumentMapper.findByJobIdAndStatuses(
                eq("exp_001"),
                eq(List.of(DingtalkExportDocumentStatus.SUCCESS, DingtalkExportDocumentStatus.SKIPPED))
        )).thenReturn(List.of(documentA, documentB));
        when(exportDocumentMapper.findByJobIdAndStatuses(
                eq("exp_001"),
                eq(List.of(DingtalkExportDocumentStatus.FAILED))
        )).thenReturn(List.of());
        when(packageService.packageExport(any(), eq("E:/exports/dingtalk-delivery"), any(), any()))
                .thenReturn(new DocumentPackageResult(Path.of("E:/exports/dingtalk-delivery/.packages/del_fixed.zip"),
                        1024L, 2, 0));

        DocumentDeliveryCreateResponse response = service.create("request-001", request);

        assertThat(response.getDeliveryId()).startsWith("del_");
        DocumentDeliveryJob saved = deliveryJobMapper.findByDeliveryIdAndClientId(response.getDeliveryId(), "system-a");
        assertThat(saved.getStatus()).isEqualTo(DocumentDeliveryStatus.SUCCESS);
        assertThat(saved.getClientId()).isEqualTo("system-a");
        assertThat(saved.getExportJobId()).isEqualTo("exp_001");
        assertThat(saved.getPackageSizeBytes()).isEqualTo(1024L);
        assertThat(saved.getTotalDocs()).isEqualTo(2);
        assertThat(saved.getExportedDocs()).isEqualTo(2);
        assertThat(saved.getFailedDocs()).isZero();
        verify(pathResolveService).resolve("知识库/目录A");
    }

    @Test
    void rejectsDownloadBeforePackageIsReady() {
        DocumentDeliveryJob job = newJob("del_pending", DocumentDeliveryStatus.PENDING);
        deliveryJobMapper.insert(job);

        assertThatThrownBy(() -> service.download("del_pending"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("文档交付包尚未准备完成");
    }

    @Test
    void rejectsDownloadAfterPackageExpires(@TempDir Path tempDir) throws Exception {
        Path packagePath = Files.write(tempDir.resolve("del_expired.zip"), new byte[]{1, 2, 3});
        DocumentDeliveryJob job = newJob("del_expired", DocumentDeliveryStatus.SUCCESS);
        job.setPackagePath(packagePath.toString());
        job.setPackageSizeBytes(3L);
        job.setExpiresAt(LocalDateTime.now().minusSeconds(1));
        deliveryJobMapper.insert(job);

        assertThatThrownBy(() -> service.download("del_expired"))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_EXPIRED));
    }

    @Test
    void rejectsForceRefreshForFirstVersion() {
        DocumentDeliveryCreateRequest request = new DocumentDeliveryCreateRequest();
        request.setPath("知识库/目录A");
        request.setRefreshPolicy(DocumentRefreshPolicy.FORCE_REFRESH);

        assertThatThrownBy(() -> service.create("request-unsupported", request))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED));
        assertThat(deliveryJobMapper.isEmpty()).isTrue();
        verifyNoInteractions(exportService);
    }

    @Test
    void rejectsUseCacheForCurrentVersion() {
        DocumentDeliveryCreateRequest request = new DocumentDeliveryCreateRequest();
        request.setPath("知识库/目录A");
        request.setRefreshPolicy(DocumentRefreshPolicy.USE_CACHE);

        assertThatThrownBy(() -> service.create("request-unsupported", request))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED));
        assertThat(deliveryJobMapper.isEmpty()).isTrue();
        verifyNoInteractions(exportService);
    }

    @Test
    void recordsPathNotFoundWhenDingtalkNodeIsMissing() {
        properties.setDeliveryOutputDirectory("E:/exports/dingtalk-delivery");
        DocumentDeliveryCreateRequest request = new DocumentDeliveryCreateRequest();
        request.setPath("知识库/不存在目录");
        request.setRefreshPolicy(DocumentRefreshPolicy.REFRESH_IF_STALE);
        when(pathResolveService.resolve("知识库/不存在目录"))
                .thenThrow(new BusinessException(ErrorCode.DINGTALK_NODE_NOT_FOUND, "Node not found: 不存在目录"));

        DocumentDeliveryCreateResponse response = service.create("request-001", request);

        DocumentDeliveryJob saved = deliveryJobMapper.findByDeliveryIdAndClientId(response.getDeliveryId(), "system-a");
        assertThat(saved.getStatus()).isEqualTo(DocumentDeliveryStatus.FAILED);
        assertThat(saved.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_PATH_NOT_FOUND.name());
        assertThat(saved.getErrorMessage()).contains("Node not found");
    }

    @Test
    void preservesLimitErrorCodeFromFailedExportJob() {
        properties.setDeliveryOutputDirectory("E:/exports/dingtalk-delivery");
        DingtalkMarkdownExportJobResponse exportJob = new DingtalkMarkdownExportJobResponse();
        exportJob.setJobId("exp_limit");
        exportJob.setStatus(DingtalkExportJobStatus.FAILED);
        exportJob.setErrorCode(ErrorCode.DOCUMENT_DELIVERY_LIMIT_EXCEEDED.name());
        exportJob.setMessage("export failed");
        when(exportService.create(any(DingtalkMarkdownExportCreateRequest.class)))
                .thenReturn(new DingtalkMarkdownExportCreateResponse("exp_limit", DingtalkExportJobStatus.PENDING));
        when(exportService.get("exp_limit")).thenReturn(exportJob);

        DocumentDeliveryCreateResponse response = service.create("limit-001", request("知识库/目录A"));

        DocumentDeliveryJob saved = deliveryJobMapper.findByDeliveryIdAndClientId(response.getDeliveryId(), "system-a");
        assertThat(saved.getStatus()).isEqualTo(DocumentDeliveryStatus.FAILED);
        assertThat(saved.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_LIMIT_EXCEEDED.name());
        verifyNoInteractions(exportDocumentMapper, packageService);
    }

    @Test
    void keepsGenericErrorCodeForFailedExportJobWithoutStructuredErrorCode() {
        properties.setDeliveryOutputDirectory("E:/exports/dingtalk-delivery");
        DingtalkMarkdownExportJobResponse exportJob = new DingtalkMarkdownExportJobResponse();
        exportJob.setJobId("exp_generic");
        exportJob.setStatus(DingtalkExportJobStatus.FAILED);
        exportJob.setMessage("export failed");
        when(exportService.create(any(DingtalkMarkdownExportCreateRequest.class)))
                .thenReturn(new DingtalkMarkdownExportCreateResponse("exp_generic", DingtalkExportJobStatus.PENDING));
        when(exportService.get("exp_generic")).thenReturn(exportJob);

        DocumentDeliveryCreateResponse response = service.create("generic-001", request("知识库/目录A"));

        DocumentDeliveryJob saved = deliveryJobMapper.findByDeliveryIdAndClientId(response.getDeliveryId(), "system-a");
        assertThat(saved.getStatus()).isEqualTo(DocumentDeliveryStatus.FAILED);
        assertThat(saved.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_EXPORT_FAILED.name());
    }

    @Test
    void returnsStructuredFailureWithoutInternalMetadata() {
        DocumentDeliveryJob job = newJob("del_failed", DocumentDeliveryStatus.FAILED);
        job.setExportJobId("exp_internal");
        job.setPackagePath("E:/internal/del_failed.zip");
        job.setErrorCode(ErrorCode.DOCUMENT_DELIVERY_PATH_NOT_FOUND.name());
        job.setErrorMessage("目录不存在");
        deliveryJobMapper.insert(job);

        var response = service.get("del_failed");

        assertThat(response.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_PATH_NOT_FOUND.name());
        assertThat(response.getErrorMessage()).isEqualTo("目录不存在");
    }

    @Test
    void marksPersistedJobFailedWhenDeliveryExecutorRejectsSubmission() {
        Executor rejectingExecutor = command -> {
            throw new RejectedExecutionException("queue full");
        };
        DocumentDeliveryServiceImpl rejectingService = new DocumentDeliveryServiceImpl(
                deliveryJobMapper,
                pathResolveService,
                exportService,
                exportDocumentMapper,
                packageService,
                rejectingExecutor,
                properties,
                clientContext,
                clientPathMapper,
                new DocumentDeliveryRequestFingerprint(),
                documentDeliveryProperties
        );
        DocumentDeliveryCreateRequest request = new DocumentDeliveryCreateRequest();
        request.setPath("知识库/目录A");
        request.setRefreshPolicy(DocumentRefreshPolicy.REFRESH_IF_STALE);

        assertThatThrownBy(() -> rejectingService.create("request-busy", request))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_BUSY));

        assertThat(deliveryJobMapper.jobs.values()).singleElement().satisfies(job -> {
            assertThat(job.getStatus()).isEqualTo(DocumentDeliveryStatus.FAILED);
            assertThat(job.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_BUSY.name());
            assertThat(job.getFinishedAt()).isNotNull();
        });
        verifyNoInteractions(pathResolveService, exportService, packageService);
    }

    @Test
    void allowsExactPathPrefixAndDescendants() {
        when(clientPathMapper.findAllowedPathPrefixesByClientId("system-a"))
                .thenReturn(List.of("知识库A/研发部", "知识库B/产品部"));
        DocumentDeliveryServiceImpl queuedService = serviceWithExecutor(command -> {
        });

        DocumentDeliveryCreateRequest exact = request("知识库A/研发部");
        DocumentDeliveryCreateRequest descendant = request("知识库A/研发部/项目一");
        DocumentDeliveryCreateRequest secondPrefix = request("知识库B/产品部/项目二");

        DocumentDeliveryCreateResponse exactResponse = queuedService.create("allowed-exact", exact);
        DocumentDeliveryCreateResponse descendantResponse = queuedService.create("allowed-descendant", descendant);
        DocumentDeliveryCreateResponse secondPrefixResponse = queuedService.create("allowed-second", secondPrefix);

        assertThat(deliveryJobMapper.findByDeliveryIdAndClientId(exactResponse.getDeliveryId(), "system-a")).isNotNull();
        assertThat(deliveryJobMapper.findByDeliveryIdAndClientId(descendantResponse.getDeliveryId(), "system-a")).isNotNull();
        assertThat(deliveryJobMapper.findByDeliveryIdAndClientId(secondPrefixResponse.getDeliveryId(), "system-a"))
                .isNotNull();
    }

    @Test
    void rejectsPathsOutsideCompleteAllowedPrefixSegments() {
        when(clientPathMapper.findAllowedPathPrefixesByClientId("system-a"))
                .thenReturn(List.of("知识库A/研发部", "知识库B/产品部"));
        DocumentDeliveryServiceImpl queuedService = serviceWithExecutor(command -> {
        });

        assertThatThrownBy(() -> queuedService.create("forbidden-1", request("知识库A/财务部")))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_PATH_FORBIDDEN));
        assertThatThrownBy(() -> queuedService.create("forbidden-2", request("知识库A/研发部2")))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_PATH_FORBIDDEN));
        assertThatThrownBy(() -> queuedService.create("forbidden-3", request("知识库B/研发部")))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_PATH_FORBIDDEN));
        assertThatThrownBy(() -> queuedService.create("forbidden-4", request("知识库A/研发部/../财务部")))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_PATH_FORBIDDEN));
        assertThat(deliveryJobMapper.isEmpty()).isTrue();
    }

    @Test
    void rejectsEveryPathWhenClientHasNoPathPermissions() {
        when(clientPathMapper.findAllowedPathPrefixesByClientId("system-a")).thenReturn(List.of());
        DocumentDeliveryServiceImpl queuedService = serviceWithExecutor(command -> {
        });

        assertThatThrownBy(() -> queuedService.create("no-permission", request("知识库A/研发部")))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_PATH_FORBIDDEN));
        assertThat(deliveryJobMapper.isEmpty()).isTrue();
    }

    @Test
    void hidesOtherClientsJobFromQueryAndDownload(@TempDir Path tempDir) throws Exception {
        Path packagePath = Files.write(tempDir.resolve("del-owned.zip"), new byte[]{1, 2, 3});
        DocumentDeliveryJob job = newJob("del-owned", DocumentDeliveryStatus.SUCCESS);
        job.setClientId("system-a");
        job.setPackagePath(packagePath.toString());
        job.setPackageSizeBytes(3L);
        deliveryJobMapper.insert(job);
        when(clientContext.requireClientId()).thenReturn("system-b");

        assertThatThrownBy(() -> service.get("del-owned"))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_NOT_FOUND));
        assertThatThrownBy(() -> service.download("del-owned"))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_NOT_FOUND));

        when(clientContext.requireClientId()).thenReturn("system-a");
        assertThat(service.get("del-owned").getDeliveryId()).isEqualTo("del-owned");
        assertThat(service.download("del-owned").path()).isEqualTo(packagePath);
    }

    @Test
    void reusesExistingJobForSameClientKeyAndFingerprint() {
        DocumentDeliveryServiceImpl queuedService = serviceWithExecutor(command -> {
        });
        DocumentDeliveryCreateRequest request = request("知识库/目录A");

        DocumentDeliveryCreateResponse first = queuedService.create("repeat-001", request);
        DocumentDeliveryCreateResponse repeated = queuedService.create("repeat-001", request);

        assertThat(repeated.getDeliveryId()).isEqualTo(first.getDeliveryId());
        assertThat(deliveryJobMapper.jobs).hasSize(1);
    }

    @Test
    void normalizesIdempotencyKeyCaseConsistentlyAcrossDatabases() {
        DocumentDeliveryServiceImpl queuedService = serviceWithExecutor(command -> {
        });
        DocumentDeliveryCreateRequest request = request("知识库/目录A");

        DocumentDeliveryCreateResponse first = queuedService.create("Order-001", request);
        DocumentDeliveryCreateResponse repeated = queuedService.create("order-001", request);

        assertThat(repeated.getDeliveryId()).isEqualTo(first.getDeliveryId());
        assertThat(deliveryJobMapper.jobs).hasSize(1);
    }

    @Test
    void rejectsNonAsciiIdempotencyKeyToKeepDatabaseSemanticsStable() {
        DocumentDeliveryServiceImpl queuedService = serviceWithExecutor(command -> {
        });

        assertThatThrownBy(() -> queuedService.create("résumé-001", request("知识库/目录A")))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.PARAM_ERROR));
        assertThat(deliveryJobMapper.jobs).isEmpty();
    }

    @Test
    void rejectsSameClientKeyWithDifferentFingerprint() {
        DocumentDeliveryServiceImpl queuedService = serviceWithExecutor(command -> {
        });
        queuedService.create("conflict-001", request("知识库/目录A"));

        assertThatThrownBy(() -> queuedService.create("conflict-001", request("知识库/目录B")))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.DOCUMENT_DELIVERY_IDEMPOTENCY_CONFLICT));
        assertThat(deliveryJobMapper.jobs).hasSize(1);
    }

    @Test
    void allowsDifferentClientsToUseSameIdempotencyKey() {
        when(clientPathMapper.findAllowedPathPrefixesByClientId("system-b")).thenReturn(List.of("知识库"));
        DocumentDeliveryServiceImpl queuedService = serviceWithExecutor(command -> {
        });

        DocumentDeliveryCreateResponse clientA = queuedService.create("shared-001", request("知识库/目录A"));
        when(clientContext.requireClientId()).thenReturn("system-b");
        DocumentDeliveryCreateResponse clientB = queuedService.create("shared-001", request("知识库/目录A"));

        assertThat(clientB.getDeliveryId()).isNotEqualTo(clientA.getDeliveryId());
        assertThat(deliveryJobMapper.jobs).hasSize(2);
    }

    @Test
    void reloadsExistingJobWhenConcurrentInsertWins() {
        DocumentDeliveryJobMapper mapper = mock(DocumentDeliveryJobMapper.class);
        DocumentDeliveryCreateRequest request = request("知识库/目录A");
        DocumentDeliveryRequestFingerprint fingerprint = new DocumentDeliveryRequestFingerprint();
        DocumentDeliveryJob winner = newJob("del_winner", DocumentDeliveryStatus.PENDING);
        winner.setIdempotencyKey("race-001");
        winner.setRequestFingerprint(fingerprint.fingerprint(request));
        when(mapper.findByClientIdAndIdempotencyKey("system-a", "race-001"))
                .thenReturn(null, winner);
        when(mapper.insert(any())).thenThrow(new DuplicateKeyException("duplicate"));
        DocumentDeliveryServiceImpl racingService = new DocumentDeliveryServiceImpl(
                mapper, pathResolveService, exportService, exportDocumentMapper, packageService,
                directExecutor, properties, clientContext, clientPathMapper, fingerprint, documentDeliveryProperties);

        DocumentDeliveryCreateResponse response = racingService.create("race-001", request);

        assertThat(response.getDeliveryId()).isEqualTo("del_winner");
        verify(mapper, times(2)).findByClientIdAndIdempotencyKey("system-a", "race-001");
        verifyNoInteractions(pathResolveService, exportService, packageService);
    }

    private DocumentDeliveryServiceImpl serviceWithExecutor(Executor executor) {
        return new DocumentDeliveryServiceImpl(
                deliveryJobMapper, pathResolveService, exportService, exportDocumentMapper,
                packageService, executor, properties, clientContext, clientPathMapper,
                new DocumentDeliveryRequestFingerprint(), documentDeliveryProperties);
    }

    private DocumentDeliveryCreateRequest request(String path) {
        DocumentDeliveryCreateRequest request = new DocumentDeliveryCreateRequest();
        request.setPath(path);
        request.setRefreshPolicy(DocumentRefreshPolicy.REFRESH_IF_STALE);
        return request;
    }

    private DocumentDeliveryJob newJob(String deliveryId, DocumentDeliveryStatus status) {
        LocalDateTime now = LocalDateTime.now();
        DocumentDeliveryJob job = new DocumentDeliveryJob();
        job.setDeliveryId(deliveryId);
        job.setClientId("system-a");
        job.setSourceType(DocumentSourceType.DINGTALK_WIKI);
        job.setSourcePath("知识库/目录A");
        job.setIncludeSubfolders(true);
        job.setRefreshPolicy(DocumentRefreshPolicy.REFRESH_IF_STALE);
        job.setStatus(status);
        job.setTotalDocs(0);
        job.setExportedDocs(0);
        job.setFailedDocs(0);
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        return job;
    }

    private static class InMemoryDeliveryJobMapper implements DocumentDeliveryJobMapper {
        private final Map<String, DocumentDeliveryJob> jobs = new LinkedHashMap<>();

        private boolean isEmpty() {
            return jobs.isEmpty();
        }

        @Override
        public int insert(DocumentDeliveryJob job) {
            job.setId((long) jobs.size() + 1);
            jobs.put(job.getDeliveryId(), job);
            return 1;
        }

        @Override
        public DocumentDeliveryJob findByDeliveryIdAndClientId(String deliveryId, String clientId) {
            DocumentDeliveryJob job = jobs.get(deliveryId);
            return job != null && clientId.equals(job.getClientId()) ? job : null;
        }

        @Override
        public int update(DocumentDeliveryJob job) {
            jobs.put(job.getDeliveryId(), job);
            return 1;
        }

        @Override
        public DocumentDeliveryJob findByClientIdAndIdempotencyKey(String clientId, String idempotencyKey) {
            return jobs.values().stream()
                    .filter(job -> clientId.equals(job.getClientId()))
                    .filter(job -> idempotencyKey.equals(job.getIdempotencyKey()))
                    .findFirst()
                    .orElse(null);
        }

        @Override
        public List<DocumentDeliveryJob> findExpiredSuccessfulJobs(LocalDateTime now) {
            return jobs.values().stream()
                    .filter(job -> job.getStatus() == DocumentDeliveryStatus.SUCCESS)
                    .filter(job -> job.getExpiresAt() != null && !job.getExpiresAt().isAfter(now))
                    .toList();
        }

        @Override
        public int expireSuccessfulJob(String deliveryId, LocalDateTime now) {
            DocumentDeliveryJob job = jobs.get(deliveryId);
            if (job == null || job.getStatus() != DocumentDeliveryStatus.SUCCESS
                    || job.getExpiresAt() == null || job.getExpiresAt().isAfter(now)) {
                return 0;
            }
            job.setStatus(DocumentDeliveryStatus.EXPIRED);
            job.setUpdatedAt(now);
            return 1;
        }

        @Override
        public int failNonTerminalJobsUpdatedBefore(LocalDateTime cutoff,
                                                    String errorCode,
                                                    String message,
                                                    LocalDateTime finishedAt) {
            int updated = 0;
            for (DocumentDeliveryJob job : jobs.values()) {
                if (job.getUpdatedAt().isBefore(cutoff)
                        && List.of(DocumentDeliveryStatus.PENDING, DocumentDeliveryStatus.RESOLVING,
                        DocumentDeliveryStatus.EXPORTING, DocumentDeliveryStatus.PACKAGING).contains(job.getStatus())) {
                    job.setStatus(DocumentDeliveryStatus.FAILED);
                    job.setErrorCode(errorCode);
                    job.setErrorMessage(message);
                    job.setMessage(message);
                    job.setFinishedAt(finishedAt);
                    job.setUpdatedAt(finishedAt);
                    updated++;
                }
            }
            return updated;
        }
    }
}

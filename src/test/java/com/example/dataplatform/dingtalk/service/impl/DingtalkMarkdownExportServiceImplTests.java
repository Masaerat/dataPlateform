package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.dingtalk.domain.dto.DingtalkMarkdownExportCreateRequest;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkDocumentSyncState;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportJob;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportJobMapper;
import com.example.dataplatform.dingtalk.mapper.DingtalkDocumentSyncStateMapper;
import com.example.dataplatform.dingtalk.service.impl.DingtalkDocumentCollector;
import com.example.dataplatform.dingtalk.service.impl.DingtalkDocumentTaskScheduler;
import com.example.dataplatform.dingtalk.service.impl.DingtalkWikiPathResolver;
import com.example.dataplatform.dingtalk.service.impl.WikiPathParser;
import com.example.dataplatform.dingtalk.domain.internal.CollectedDingtalkDocument;
import com.example.dataplatform.dingtalk.domain.internal.ParsedWikiPath;
import com.example.dataplatform.dingtalk.domain.internal.ResolvedWikiFolder;
import com.example.dataplatform.dingtalk.domain.internal.PublishedDocumentCache;
import com.example.dataplatform.dingtalk.service.cache.ImmutableDocumentCachePublisher;
import com.example.dataplatform.dingtalk.service.cache.ReadableDocumentSnapshotPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import java.nio.file.Path;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DingtalkMarkdownExportServiceImplTests {
    @Mock
    private DingtalkExportJobMapper jobMapper;
    @Mock
    private DingtalkExportDocumentMapper documentMapper;
    @Mock
    private WikiPathParser pathParser;
    @Mock
    private DingtalkWikiPathResolver pathResolver;
    @Mock
    private DingtalkDocumentCollector documentCollector;
    @Mock
    private DingtalkDocumentTaskScheduler taskScheduler;
    @Mock
    private DingtalkDocumentIncrementalPlanner incrementalPlanner;
    @Mock
    private DingtalkDocumentSyncStateMapper syncStateMapper;
    @Mock
    private ImmutableDocumentCachePublisher cachePublisher;
    @Mock
    private ReadableDocumentSnapshotPublisher readableSnapshotPublisher;

    private final Executor sameThreadExecutor = Runnable::run;

    @BeforeEach
    void stubPublishedCache() {
        org.mockito.Mockito.lenient().when(cachePublisher.publish(any(), any(), any(), any(), any(), any()))
                .thenReturn(new PublishedDocumentCache(Path.of("E:/cache/workspace/doc/published"), "published"));
    }

    @Test
    void createPersistsJobDiscoversDocumentsAndSchedulesExport() {
        DingtalkMarkdownExportCreateRequest request = new DingtalkMarkdownExportCreateRequest();
        request.setWikiPath("workspace/folder");
        request.setOutputDirectory("E:/exports/dingtalk");
        DingtalkExportProperties properties = new DingtalkExportProperties();
        properties.setOperatorId("configured-operator");

        ParsedWikiPath parsed = new ParsedWikiPath("workspace", List.of("folder"));
        ResolvedWikiFolder folder = new ResolvedWikiFolder("workspace", List.of("folder"), "node-1");
        AtomicReference<DingtalkExportJob> persistedJob = new AtomicReference<>();

        when(pathParser.parse("workspace/folder")).thenReturn(parsed);
        doAnswer(invocation -> {
            persistedJob.set(invocation.getArgument(0));
            return 1;
        }).when(jobMapper).insert(any());
        when(jobMapper.findByJobId(any())).thenAnswer(invocation -> persistedJob.get());
        when(pathResolver.resolve("configured-operator", parsed)).thenReturn(folder);
        when(documentCollector.collect("configured-operator", folder, true))
                .thenReturn(List.of(new CollectedDingtalkDocument("doc-1", "Doc 1", List.of("folder", "Doc 1"))));
        when(incrementalPlanner.createPlan(eq("workspace"), any(), any())).thenAnswer(invocation -> {
            List<CollectedDingtalkDocument> documents = invocation.getArgument(2);
            return documents.stream()
                    .map(document -> new com.example.dataplatform.dingtalk.domain.internal.DingtalkDocumentExportPlan(
                            document, DingtalkExportDocumentStatus.PENDING))
                    .toList();
        });
        when(documentMapper.findByJobId(any())).thenAnswer(invocation -> {
            DingtalkExportDocument document = new DingtalkExportDocument();
            document.setStatus(DingtalkExportDocumentStatus.SUCCESS);
            document.setLocalPath("E:/staging/doc-1");
            return List.of(document);
        });

        var service = new DingtalkMarkdownExportServiceImpl(jobMapper, documentMapper, pathParser,
                pathResolver, documentCollector, taskScheduler, incrementalPlanner, syncStateMapper, cachePublisher,
                readableSnapshotPublisher,
                sameThreadExecutor, new ObjectMapper(), properties);

        var response = service.create(request);

        assertThat(response.getJobId()).startsWith("exp_");
        assertThat(response.getStatus()).isEqualTo(DingtalkExportJobStatus.PENDING);
        assertThat(persistedJob.get().getFolderPathJson()).isEqualTo("[\"folder\"]");
        ArgumentCaptor<List<DingtalkExportDocument>> documents = ArgumentCaptor.forClass(List.class);
        verify(documentMapper).batchInsert(documents.capture());
        assertThat(documents.getValue()).hasSize(1);
        assertThat(documents.getValue().getFirst().getStatus()).isEqualTo(DingtalkExportDocumentStatus.PENDING);
        assertThat(persistedJob.get().getOperatorId()).isEqualTo("configured-operator");
        ArgumentCaptor<Path> outputRoot = ArgumentCaptor.forClass(Path.class);
        verify(taskScheduler).process(eq("configured-operator"), eq(response.getJobId()), outputRoot.capture());
        assertThat(outputRoot.getValue().toString().replace('\\', '/')).endsWith("E:/exports/dingtalk");
        assertThat(persistedJob.get().getOutputDirectory().replace('\\', '/')).endsWith("E:/exports/dingtalk");
        assertThat(persistedJob.get().getOutputDirectory()).doesNotContain(response.getJobId());
        assertThat(persistedJob.get().getStatus()).isEqualTo(DingtalkExportJobStatus.SUCCESS);
        assertThat(persistedJob.get().getExportedDocs()).isEqualTo(1);
    }

    @Test
    void createPersistsDiscoveredDocumentsInBatchesBeforeSchedulingExport() {
        DingtalkMarkdownExportCreateRequest request = new DingtalkMarkdownExportCreateRequest();
        request.setWikiPath("workspace/folder");
        request.setOutputDirectory("E:/exports/dingtalk");
        DingtalkExportProperties properties = new DingtalkExportProperties();
        properties.setOperatorId("configured-operator");

        ParsedWikiPath parsed = new ParsedWikiPath("workspace", List.of("folder"));
        ResolvedWikiFolder folder = new ResolvedWikiFolder("workspace", List.of("folder"), "node-1");
        AtomicReference<DingtalkExportJob> persistedJob = new AtomicReference<>();
        List<String> jobUpdateSnapshots = new ArrayList<>();
        List<CollectedDingtalkDocument> collectedDocuments = IntStream.range(0, 1200)
                .mapToObj(index -> new CollectedDingtalkDocument(
                        "doc-" + index,
                        "Doc " + index,
                        List.of("folder", "Doc " + index)
                ))
                .toList();

        when(pathParser.parse("workspace/folder")).thenReturn(parsed);
        doAnswer(invocation -> {
            persistedJob.set(invocation.getArgument(0));
            return 1;
        }).when(jobMapper).insert(any());
        doAnswer(invocation -> {
            DingtalkExportJob job = invocation.getArgument(0);
            jobUpdateSnapshots.add(job.getMessage() + ":" + job.getTotalDocs() + ":" + job.getPendingDocs());
            return 1;
        }).when(jobMapper).updateStatusAndCounts(any());
        when(jobMapper.findByJobId(any())).thenAnswer(invocation -> persistedJob.get());
        when(pathResolver.resolve("configured-operator", parsed)).thenReturn(folder);
        when(documentCollector.collect("configured-operator", folder, true)).thenReturn(collectedDocuments);
        when(incrementalPlanner.createPlan(eq("workspace"), any(), any())).thenAnswer(invocation -> {
            List<CollectedDingtalkDocument> documents = invocation.getArgument(2);
            return documents.stream()
                    .map(document -> new com.example.dataplatform.dingtalk.domain.internal.DingtalkDocumentExportPlan(
                            document, DingtalkExportDocumentStatus.PENDING))
                    .toList();
        });
        when(documentMapper.findByJobId(any())).thenReturn(List.of());

        var service = new DingtalkMarkdownExportServiceImpl(jobMapper, documentMapper, pathParser,
                pathResolver, documentCollector, taskScheduler, incrementalPlanner, syncStateMapper, cachePublisher,
                readableSnapshotPublisher,
                sameThreadExecutor, new ObjectMapper(), properties);

        var response = service.create(request);

        ArgumentCaptor<List<DingtalkExportDocument>> batches = ArgumentCaptor.forClass(List.class);
        verify(documentMapper, times(3)).batchInsert(batches.capture());
        assertThat(batches.getAllValues()).extracting(List::size).containsExactly(500, 500, 200);
        assertThat(batches.getAllValues().stream().flatMap(List::stream).map(DingtalkExportDocument::getDentryUuid))
                .hasSize(1200)
                .contains("doc-0", "doc-1199");
        verify(taskScheduler).process(eq("configured-operator"), eq(response.getJobId()), any());
        assertThat(persistedJob.get().getTotalDocs()).isEqualTo(1200);
        assertThat(jobUpdateSnapshots).contains("Documents collected:1200:1200");
    }

    @Test
    void createSkipsUnchangedDocumentsAndUpdatesSyncStateOnlyForSuccessfulExports() {
        DingtalkMarkdownExportCreateRequest request = new DingtalkMarkdownExportCreateRequest();
        request.setWikiPath("workspace/folder");
        request.setOutputDirectory("E:/exports/dingtalk");
        DingtalkExportProperties properties = new DingtalkExportProperties();
        properties.setOperatorId("configured-operator");

        ParsedWikiPath parsed = new ParsedWikiPath("workspace", List.of("folder"));
        ResolvedWikiFolder folder = new ResolvedWikiFolder("workspace", List.of("folder"), "node-1");
        CollectedDingtalkDocument changed = new CollectedDingtalkDocument("doc-changed", "Changed", List.of("folder", "Changed"));
        CollectedDingtalkDocument unchanged = new CollectedDingtalkDocument("doc-unchanged", "Unchanged", List.of("folder", "Unchanged"));
        AtomicReference<DingtalkExportJob> persistedJob = new AtomicReference<>();

        when(pathParser.parse("workspace/folder")).thenReturn(parsed);
        doAnswer(invocation -> {
            persistedJob.set(invocation.getArgument(0));
            return 1;
        }).when(jobMapper).insert(any());
        when(jobMapper.findByJobId(any())).thenAnswer(invocation -> persistedJob.get());
        when(pathResolver.resolve("configured-operator", parsed)).thenReturn(folder);
        when(documentCollector.collect("configured-operator", folder, true)).thenReturn(List.of(changed, unchanged));
        when(incrementalPlanner.createPlan(eq("workspace"), any(), eq(List.of(changed, unchanged)))).thenReturn(List.of(
                new com.example.dataplatform.dingtalk.domain.internal.DingtalkDocumentExportPlan(changed, DingtalkExportDocumentStatus.PENDING),
                new com.example.dataplatform.dingtalk.domain.internal.DingtalkDocumentExportPlan(unchanged, DingtalkExportDocumentStatus.SKIPPED)
        ));
        when(documentMapper.findByJobId(any())).thenAnswer(invocation -> {
            DingtalkExportDocument success = new DingtalkExportDocument();
            success.setJobId(persistedJob.get().getJobId());
            success.setDentryUuid("doc-changed");
            success.setDocName("Changed");
            success.setSourcePathJson("[\"folder\",\"Changed\"]");
            success.setStatus(DingtalkExportDocumentStatus.SUCCESS);
            success.setLocalPath("E:/exports/dingtalk/Changed");
            success.setRemoteUpdatedAt(LocalDateTime.parse("2026-07-29T12:00:00.123"));

            DingtalkExportDocument skipped = new DingtalkExportDocument();
            skipped.setJobId(persistedJob.get().getJobId());
            skipped.setDentryUuid("doc-unchanged");
            skipped.setDocName("Unchanged");
            skipped.setSourcePathJson("[\"folder\",\"Unchanged\"]");
            skipped.setStatus(DingtalkExportDocumentStatus.SKIPPED);
            return List.of(success, skipped);
        });

        var service = new DingtalkMarkdownExportServiceImpl(jobMapper, documentMapper, pathParser,
                pathResolver, documentCollector, taskScheduler, incrementalPlanner, syncStateMapper, cachePublisher,
                readableSnapshotPublisher,
                sameThreadExecutor, new ObjectMapper(), properties);

        service.create(request);

        ArgumentCaptor<List<DingtalkExportDocument>> documents = ArgumentCaptor.forClass(List.class);
        verify(documentMapper).batchInsert(documents.capture());
        assertThat(documents.getValue()).extracting(document -> document.getDentryUuid() + ":" + document.getStatus())
                .containsExactly(
                        "doc-changed:" + DingtalkExportDocumentStatus.PENDING,
                        "doc-unchanged:" + DingtalkExportDocumentStatus.SKIPPED
                );
        ArgumentCaptor<DingtalkDocumentSyncState> syncState = ArgumentCaptor.forClass(DingtalkDocumentSyncState.class);
        verify(syncStateMapper, times(1)).updateIfNotOlder(syncState.capture());
        assertThat(syncState.getValue().getRemoteUpdatedAt())
                .isEqualTo(LocalDateTime.parse("2026-07-29T12:00:00"));
        ArgumentCaptor<List<DingtalkExportDocument>> readableDocuments = ArgumentCaptor.forClass(List.class);
        verify(readableSnapshotPublisher).publish(eq(persistedJob.get()), readableDocuments.capture());
        assertThat(readableDocuments.getValue())
                .extracting(DingtalkExportDocument::getStatus)
                .containsExactly(DingtalkExportDocumentStatus.SUCCESS, DingtalkExportDocumentStatus.SKIPPED);
    }

    @Test
    void createMarksStaleActiveDocumentsFailedBeforeFinishingJob() {
        DingtalkMarkdownExportCreateRequest request = new DingtalkMarkdownExportCreateRequest();
        request.setWikiPath("workspace/folder");
        request.setOutputDirectory("E:/exports/dingtalk");
        DingtalkExportProperties properties = new DingtalkExportProperties();
        properties.setOperatorId("configured-operator");
        properties.setJobTimeoutSeconds(1);

        ParsedWikiPath parsed = new ParsedWikiPath("workspace", List.of("folder"));
        ResolvedWikiFolder folder = new ResolvedWikiFolder("workspace", List.of("folder"), "node-1");
        CollectedDingtalkDocument successDoc = new CollectedDingtalkDocument("doc-success", "Success", List.of("folder", "Success"));
        CollectedDingtalkDocument staleDoc = new CollectedDingtalkDocument("doc-stale", "Stale", List.of("folder", "Stale"));
        AtomicReference<DingtalkExportJob> persistedJob = new AtomicReference<>();
        AtomicReference<DingtalkExportDocument> staleDocument = new AtomicReference<>();

        when(pathParser.parse("workspace/folder")).thenReturn(parsed);
        doAnswer(invocation -> {
            persistedJob.set(invocation.getArgument(0));
            return 1;
        }).when(jobMapper).insert(any());
        when(jobMapper.findByJobId(any())).thenAnswer(invocation -> persistedJob.get());
        when(pathResolver.resolve("configured-operator", parsed)).thenReturn(folder);
        when(documentCollector.collect("configured-operator", folder, true)).thenReturn(List.of(successDoc, staleDoc));
        when(incrementalPlanner.createPlan(eq("workspace"), any(), any())).thenReturn(List.of(
                new com.example.dataplatform.dingtalk.domain.internal.DingtalkDocumentExportPlan(successDoc, DingtalkExportDocumentStatus.PENDING),
                new com.example.dataplatform.dingtalk.domain.internal.DingtalkDocumentExportPlan(staleDoc, DingtalkExportDocumentStatus.PENDING)
        ));
        when(documentMapper.findActiveDocumentsStartedBefore(any(), any())).thenAnswer(invocation -> {
            DingtalkExportDocument document = new DingtalkExportDocument();
            document.setJobId(persistedJob.get().getJobId());
            document.setDentryUuid("doc-stale");
            document.setDocName("Stale");
            document.setStatus(DingtalkExportDocumentStatus.RUNNING);
            document.setStartedAt(LocalDateTime.now().minusMinutes(10));
            staleDocument.set(document);
            return List.of(document);
        });
        when(documentMapper.findByJobId(any())).thenAnswer(invocation -> {
            DingtalkExportDocument success = new DingtalkExportDocument();
            success.setStatus(DingtalkExportDocumentStatus.SUCCESS);
            success.setLocalPath("E:/staging/doc-success");
            DingtalkExportDocument failed = staleDocument.get();
            return failed == null ? List.of(success) : List.of(success, failed);
        });

        var service = new DingtalkMarkdownExportServiceImpl(jobMapper, documentMapper, pathParser,
                pathResolver, documentCollector, taskScheduler, incrementalPlanner, syncStateMapper, cachePublisher,
                readableSnapshotPublisher,
                sameThreadExecutor, new ObjectMapper(), properties);

        service.create(request);

        assertThat(staleDocument.get().getStatus()).isEqualTo(DingtalkExportDocumentStatus.FAILED);
        assertThat(staleDocument.get().getErrorCode()).isEqualTo("DINGTALK_EXPORT_TIMEOUT");
        assertThat(staleDocument.get().getFinishedAt()).isNotNull();
        assertThat(persistedJob.get().getStatus()).isEqualTo(DingtalkExportJobStatus.PARTIAL_SUCCESS);
        assertThat(persistedJob.get().getFailedDocs()).isEqualTo(1);
        verify(documentMapper).updateProgress(staleDocument.get());
    }

    @Test
    void getMapsPersistedJobAndParsesFolderPath() {
        DingtalkExportJob job = new DingtalkExportJob();
        job.setJobId("exp_001");
        job.setStatus(DingtalkExportJobStatus.SUCCESS);
        job.setWikiPath("workspace/folder");
        job.setWorkspaceName("workspace");
        job.setFolderPathJson("[\"folder\",\"child\"]");
        job.setOutputDirectory("E:/exports/dingtalk/exp_001");
        job.setTotalDocs(2);
        job.setExportedDocs(2);
        job.setFailedDocs(0);
        when(jobMapper.findByJobId("exp_001")).thenReturn(job);
        DingtalkExportProperties properties = new DingtalkExportProperties();
        properties.setOperatorId("configured-operator");

        var service = new DingtalkMarkdownExportServiceImpl(jobMapper, documentMapper, pathParser,
                pathResolver, documentCollector, taskScheduler, incrementalPlanner, syncStateMapper, cachePublisher,
                readableSnapshotPublisher,
                sameThreadExecutor, new ObjectMapper(), properties);

        var response = service.get("exp_001");

        assertThat(response.getJobId()).isEqualTo("exp_001");
        assertThat(response.getFolderPath()).containsExactly("folder", "child");
        assertThat(response.getExportedDocs()).isEqualTo(2);
    }

    @Test
    void createPersistsBusinessErrorCodeAndReturnsItFromFailedJob() {
        DingtalkMarkdownExportCreateRequest request = new DingtalkMarkdownExportCreateRequest();
        request.setWikiPath("workspace/folder");
        request.setOutputDirectory("E:/exports/dingtalk");
        DingtalkExportProperties properties = new DingtalkExportProperties();
        properties.setOperatorId("configured-operator");
        ParsedWikiPath parsed = new ParsedWikiPath("workspace", List.of("folder"));
        ResolvedWikiFolder folder = new ResolvedWikiFolder("workspace", List.of("folder"), "node-1");
        AtomicReference<DingtalkExportJob> persistedJob = new AtomicReference<>();

        when(pathParser.parse("workspace/folder")).thenReturn(parsed);
        doAnswer(invocation -> {
            persistedJob.set(invocation.getArgument(0));
            return 1;
        }).when(jobMapper).insert(any());
        when(jobMapper.findByJobId(any())).thenAnswer(invocation -> persistedJob.get());
        when(pathResolver.resolve("configured-operator", parsed)).thenReturn(folder);
        when(documentCollector.collect("configured-operator", folder, true)).thenThrow(
                new BusinessException(ErrorCode.DOCUMENT_DELIVERY_LIMIT_EXCEEDED, "too many documents"));

        var service = new DingtalkMarkdownExportServiceImpl(jobMapper, documentMapper, pathParser,
                pathResolver, documentCollector, taskScheduler, incrementalPlanner, syncStateMapper, cachePublisher,
                readableSnapshotPublisher,
                sameThreadExecutor, new ObjectMapper(), properties);

        var createResponse = service.create(request);
        var response = service.get(createResponse.getJobId());

        assertThat(persistedJob.get().getStatus()).isEqualTo(DingtalkExportJobStatus.FAILED);
        assertThat(persistedJob.get().getErrorCode())
                .isEqualTo(ErrorCode.DOCUMENT_DELIVERY_LIMIT_EXCEEDED.name());
        assertThat(response.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_LIMIT_EXCEEDED.name());
    }
}

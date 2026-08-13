package com.example.dataplatform.dingtalk.smoke;

import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.dingtalk.domain.dto.DingtalkMarkdownExportCreateRequest;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportJob;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import com.example.dataplatform.dingtalk.domain.internal.CollectedDingtalkDocument;
import com.example.dataplatform.dingtalk.domain.internal.ParsedWikiPath;
import com.example.dataplatform.dingtalk.domain.internal.PublishedDocumentCache;
import com.example.dataplatform.dingtalk.domain.internal.ResolvedWikiFolder;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportJobMapper;
import com.example.dataplatform.dingtalk.service.cache.ImmutableDocumentCachePublisher;
import com.example.dataplatform.dingtalk.service.impl.DingtalkDocumentExportWorker;
import com.example.dataplatform.dingtalk.service.impl.DingtalkDocumentTaskScheduler;
import com.example.dataplatform.dingtalk.service.impl.DingtalkExportProgressService;
import com.example.dataplatform.dingtalk.service.impl.DingtalkDocumentCollector;
import com.example.dataplatform.dingtalk.service.impl.DingtalkDocumentIncrementalPlanner;
import com.example.dataplatform.dingtalk.service.impl.DingtalkMarkdownExportServiceImpl;
import com.example.dataplatform.dingtalk.service.impl.DingtalkWikiPathResolver;
import com.example.dataplatform.dingtalk.service.impl.WikiPathParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mybatis.spring.boot.test.autoconfigure.MybatisTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@MybatisTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class DingtalkExportCapacitySmokeTests {
    private static final int DOC_COUNT = Integer.getInteger("smoke.doc-count", 1000);
    private static final int CONCURRENCY = Integer.getInteger("smoke.concurrency", 8);

    @Autowired
    private DingtalkExportJobMapper jobMapper;

    @Autowired
    private DingtalkExportDocumentMapper documentMapper;

    @Test
    @EnabledIfSystemProperty(named = "smoke.enabled", matches = "true")
    void exportsManyDocumentsWithRealtimeProgressAggregation() {
        DingtalkMarkdownExportCreateRequest request = new DingtalkMarkdownExportCreateRequest();
        request.setWikiPath("workspace/folder");
        request.setOutputDirectory("E:/exports/smoke");

        WikiPathParser pathParser = mock(WikiPathParser.class);
        DingtalkWikiPathResolver pathResolver = mock(DingtalkWikiPathResolver.class);
        DingtalkDocumentCollector documentCollector = mock(DingtalkDocumentCollector.class);
        ParsedWikiPath parsedWikiPath = new ParsedWikiPath("workspace", List.of("folder"));
        ResolvedWikiFolder resolvedFolder = new ResolvedWikiFolder("workspace", List.of("folder"), "node-1");

        DingtalkDocumentExportWorker worker = mock(DingtalkDocumentExportWorker.class);
        when(pathParser.parse("workspace/folder")).thenReturn(parsedWikiPath);
        when(pathResolver.resolve("operator-1", parsedWikiPath)).thenReturn(resolvedFolder);
        when(documentCollector.collect("operator-1", resolvedFolder, true)).thenReturn(newCollectedDocuments(DOC_COUNT));
        when(worker.exportDocument(eq("operator-1"), any(), any(Path.class), any(AtomicBoolean.class)))
                .thenAnswer(invocation -> {
                    DingtalkExportDocument document = invocation.getArgument(1);
                    document.setStatus(DingtalkExportDocumentStatus.SUCCESS);
                    document.setFinishedAt(LocalDateTime.now());
                    document.setLocalPath("E:/exports/smoke/" + document.getDocName());
                    return document;
                });
        ImmutableDocumentCachePublisher cachePublisher = mock(ImmutableDocumentCachePublisher.class);
        when(cachePublisher.publish(any(Path.class), any(Path.class), eq("workspace"), any(), any(), any()))
                .thenAnswer(invocation -> {
                    String dentryUuid = invocation.getArgument(3);
                    return new PublishedDocumentCache(
                            Path.of("E:/exports/smoke/cache/workspace", dentryUuid, "smoke-version"),
                            "smoke-version");
                });

        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(CONCURRENCY);
        executor.setMaxPoolSize(CONCURRENCY);
        executor.setQueueCapacity(DOC_COUNT);
        executor.setThreadNamePrefix("capacity-smoke-");
        executor.initialize();

        try {
            DingtalkExportProgressService progressService = new DingtalkExportProgressService(jobMapper, documentMapper);
            DingtalkDocumentIncrementalPlanner incrementalPlanner = new DingtalkDocumentIncrementalPlanner(
                    mock(com.example.dataplatform.dingtalk.mapper.DingtalkDocumentSyncStateMapper.class),
                    new com.example.dataplatform.dingtalk.service.cache.DocumentCacheValidator(new ObjectMapper())
            );
            DingtalkDocumentTaskScheduler scheduler = new DingtalkDocumentTaskScheduler(
                    documentMapper,
                    worker,
                    executor,
                    progressService,
                    Duration.ofSeconds(600)
            );
            DingtalkExportProperties properties = new DingtalkExportProperties();
            properties.setOperatorId("operator-1");
            DingtalkMarkdownExportServiceImpl service = new DingtalkMarkdownExportServiceImpl(
                    jobMapper,
                    documentMapper,
                    pathParser,
                    pathResolver,
                    documentCollector,
                    scheduler,
                    incrementalPlanner,
                    mock(com.example.dataplatform.dingtalk.mapper.DingtalkDocumentSyncStateMapper.class),
                    cachePublisher,
                    mock(com.example.dataplatform.dingtalk.service.cache.ReadableDocumentSnapshotPublisher.class),
                    Runnable::run,
                    new ObjectMapper(),
                    properties
            );

            Instant started = Instant.now();
            var response = service.create(request);
            Duration elapsed = Duration.between(started, Instant.now());

            DingtalkExportJob job = jobMapper.findByJobId(response.getJobId());
            System.out.printf("DingTalk export capacity smoke: docs=%d, concurrency=%d, elapsedMs=%d%n",
                    DOC_COUNT, CONCURRENCY, elapsed.toMillis());

            assertThat(job.getStatus()).isEqualTo(DingtalkExportJobStatus.SUCCESS);
            assertThat(job.getTotalDocs()).isEqualTo(DOC_COUNT);
            assertThat(job.getExportedDocs()).isEqualTo(DOC_COUNT);
            assertThat(job.getFailedDocs()).isZero();
            assertThat(job.getPendingDocs()).isZero();
            assertThat(job.getRunningDocs()).isZero();
        } finally {
            executor.shutdown();
        }
    }

    private List<CollectedDingtalkDocument> newCollectedDocuments(int count) {
        List<CollectedDingtalkDocument> documents = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            documents.add(new CollectedDingtalkDocument(
                    "doc-" + index,
                    "Doc " + index,
                    List.of("folder", "Doc " + index)
            ));
        }
        return documents;
    }
}

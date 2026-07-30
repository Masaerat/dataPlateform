package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DingtalkDocumentTaskSchedulerTests {
    @Mock
    private DingtalkExportDocumentMapper documentMapper;
    @Mock
    private DingtalkDocumentExportWorker worker;
    @Mock
    private DingtalkExportProgressService progressService;

    private final Executor sameThreadExecutor = Runnable::run;

    @Test
    void refreshesJobProgressAfterDocumentStartsAndFinishes() {
        DingtalkExportDocument pendingDocument = new DingtalkExportDocument();
        pendingDocument.setId(1L);
        pendingDocument.setJobId("exp_scheduler_001");
        pendingDocument.setDentryUuid("doc-1");
        pendingDocument.setStatus(DingtalkExportDocumentStatus.PENDING);

        DingtalkExportDocument finishedDocument = new DingtalkExportDocument();
        finishedDocument.setId(1L);
        finishedDocument.setJobId("exp_scheduler_001");
        finishedDocument.setStatus(DingtalkExportDocumentStatus.SUCCESS);

        when(documentMapper.findByJobIdAndStatus("exp_scheduler_001", DingtalkExportDocumentStatus.PENDING))
                .thenReturn(List.of(pendingDocument));
        when(worker.exportDocument(eq("operator-1"), any(), eq(Path.of("E:/exports/job"))))
                .thenReturn(finishedDocument);

        DingtalkDocumentTaskScheduler scheduler = new DingtalkDocumentTaskScheduler(
                documentMapper,
                worker,
                sameThreadExecutor,
                progressService,
                Duration.ofSeconds(600)
        );
        scheduler.process("operator-1", "exp_scheduler_001", Path.of("E:/exports/job"));

        InOrder inOrder = inOrder(documentMapper, progressService, worker);
        inOrder.verify(documentMapper).updateProgress(pendingDocument);
        inOrder.verify(progressService).refreshCounts("exp_scheduler_001");
        inOrder.verify(worker).exportDocument(eq("operator-1"), eq(pendingDocument), eq(Path.of("E:/exports/job")));
        inOrder.verify(documentMapper).updateProgress(finishedDocument);
        inOrder.verify(progressService).refreshCounts("exp_scheduler_001");

        assertThat(pendingDocument.getStatus()).isEqualTo(DingtalkExportDocumentStatus.RUNNING);
        assertThat(pendingDocument.getStartedAt()).isNotNull();
    }

    @Test
    void marksDocumentFailedWhenWorkerExceedsDocumentTimeout() throws Exception {
        DingtalkExportDocument pendingDocument = new DingtalkExportDocument();
        pendingDocument.setId(2L);
        pendingDocument.setJobId("exp_scheduler_timeout");
        pendingDocument.setDentryUuid("doc-timeout");
        pendingDocument.setStatus(DingtalkExportDocumentStatus.PENDING);

        CountDownLatch workerEntered = new CountDownLatch(1);
        when(documentMapper.findByJobIdAndStatus("exp_scheduler_timeout", DingtalkExportDocumentStatus.PENDING))
                .thenReturn(List.of(pendingDocument));
        when(worker.exportDocument(eq("operator-1"), any(), eq(Path.of("E:/exports/job"))))
                .thenAnswer(invocation -> {
                    workerEntered.countDown();
                    Thread.sleep(5_000);
                    return invocation.getArgument(1);
                });

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            DingtalkDocumentTaskScheduler scheduler = new DingtalkDocumentTaskScheduler(
                    documentMapper,
                    worker,
                    executor,
                    progressService,
                    Duration.ofMillis(100)
            );

            scheduler.process("operator-1", "exp_scheduler_timeout", Path.of("E:/exports/job"));

            assertThat(workerEntered.getCount()).isZero();
            assertThat(pendingDocument.getStatus()).isEqualTo(DingtalkExportDocumentStatus.FAILED);
            assertThat(pendingDocument.getErrorCode()).isEqualTo("DINGTALK_EXPORT_TIMEOUT");
            assertThat(pendingDocument.getErrorMessage()).contains("timed out");
            assertThat(pendingDocument.getFinishedAt()).isNotNull();
            verify(documentMapper, atLeastOnce()).updateProgress(pendingDocument);
            verify(progressService, atLeastOnce()).refreshCounts("exp_scheduler_timeout");
        } finally {
            executor.shutdownNow();
        }
    }
}

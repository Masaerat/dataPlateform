package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.common.exception.ErrorCode;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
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
        when(worker.exportDocument(eq("operator-1"), any(), eq(Path.of("E:/exports/job")), any(AtomicBoolean.class)))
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
        inOrder.verify(worker).exportDocument(
                eq("operator-1"), eq(pendingDocument), eq(Path.of("E:/exports/job")), any(AtomicBoolean.class));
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
        when(worker.exportDocument(eq("operator-1"), any(), eq(Path.of("E:/exports/job")), any(AtomicBoolean.class)))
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

    @Test
    void signalsCancellationAndWaitsForTimedOutWorkerToActuallyStop() throws Exception {
        DingtalkExportDocument pendingDocument = new DingtalkExportDocument();
        pendingDocument.setId(3L);
        pendingDocument.setJobId("exp_scheduler_cancel");
        pendingDocument.setDentryUuid("doc-cancel");
        pendingDocument.setStatus(DingtalkExportDocumentStatus.PENDING);
        CountDownLatch workerEntered = new CountDownLatch(1);
        CountDownLatch cancellationObserved = new CountDownLatch(1);
        CountDownLatch allowWorkerExit = new CountDownLatch(1);
        AtomicReference<AtomicBoolean> cancellation = new AtomicReference<>();
        when(documentMapper.findByJobIdAndStatus("exp_scheduler_cancel", DingtalkExportDocumentStatus.PENDING))
                .thenReturn(List.of(pendingDocument));
        when(worker.exportDocument(eq("operator-1"), any(), eq(Path.of("E:/exports/job")), any(AtomicBoolean.class)))
                .thenAnswer(invocation -> {
                    AtomicBoolean token = invocation.getArgument(3);
                    cancellation.set(token);
                    workerEntered.countDown();
                    while (!token.get()) {
                        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
                    }
                    cancellationObserved.countDown();
                    Thread.interrupted();
                    allowWorkerExit.await();
                    return invocation.getArgument(1);
                });

        ExecutorService workerExecutor = Executors.newSingleThreadExecutor();
        try {
            DingtalkDocumentTaskScheduler scheduler = new DingtalkDocumentTaskScheduler(
                    documentMapper, worker, workerExecutor, progressService, Duration.ofMillis(100));
            CompletableFuture<Void> scheduling = CompletableFuture.runAsync(() ->
                    scheduler.process("operator-1", "exp_scheduler_cancel", Path.of("E:/exports/job")));

            assertThat(workerEntered.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(cancellationObserved.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(cancellation.get()).isNotNull();
            assertThat(cancellation.get().get()).isTrue();
            assertThat(scheduling).isNotDone();

            allowWorkerExit.countDown();
            scheduling.get(2, TimeUnit.SECONDS);
            assertThat(pendingDocument.getStatus()).isEqualTo(DingtalkExportDocumentStatus.FAILED);
            assertThat(pendingDocument.getErrorCode()).isEqualTo(ErrorCode.DINGTALK_EXPORT_TIMEOUT.name());
        } finally {
            allowWorkerExit.countDown();
            workerExecutor.shutdownNow();
        }
    }

    @Test
    void oneStuckWorkerDoesNotDelayCancellationOfOtherTimedOutWorkers() throws Exception {
        DingtalkExportDocument firstDocument = pendingDocument(4L, "exp_scheduler_parallel_timeout", "doc-first");
        DingtalkExportDocument secondDocument = pendingDocument(5L, "exp_scheduler_parallel_timeout", "doc-second");
        when(documentMapper.findByJobIdAndStatus(
                "exp_scheduler_parallel_timeout", DingtalkExportDocumentStatus.PENDING))
                .thenReturn(List.of(firstDocument, secondDocument));

        CountDownLatch workersEntered = new CountDownLatch(2);
        CountDownLatch firstMayExit = new CountDownLatch(1);
        CountDownLatch secondCancellationObserved = new CountDownLatch(1);
        when(worker.exportDocument(eq("operator-1"), any(), eq(Path.of("E:/exports/job")), any(AtomicBoolean.class)))
                .thenAnswer(invocation -> {
                    DingtalkExportDocument document = invocation.getArgument(1);
                    AtomicBoolean token = invocation.getArgument(3);
                    workersEntered.countDown();
                    while (!token.get()) {
                        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
                    }
                    Thread.interrupted();
                    if ("doc-first".equals(document.getDentryUuid())) {
                        firstMayExit.await();
                    } else {
                        secondCancellationObserved.countDown();
                    }
                    return document;
                });

        ExecutorService workerExecutor = Executors.newFixedThreadPool(2);
        try {
            DingtalkDocumentTaskScheduler scheduler = new DingtalkDocumentTaskScheduler(
                    documentMapper, worker, workerExecutor, progressService, Duration.ofMillis(100));
            CompletableFuture<Void> scheduling = CompletableFuture.runAsync(() ->
                    scheduler.process("operator-1", "exp_scheduler_parallel_timeout", Path.of("E:/exports/job")));

            assertThat(workersEntered.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(secondCancellationObserved.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(scheduling).isNotDone();

            firstMayExit.countDown();
            scheduling.get(2, TimeUnit.SECONDS);
        } finally {
            firstMayExit.countDown();
            workerExecutor.shutdownNow();
        }
    }

    @Test
    void marksDocumentFailedWhenWorkerExecutorRejectsSubmission() {
        DingtalkExportDocument pendingDocument = pendingDocument(6L, "exp_scheduler_rejected", "doc-rejected");
        when(documentMapper.findByJobIdAndStatus("exp_scheduler_rejected", DingtalkExportDocumentStatus.PENDING))
                .thenReturn(List.of(pendingDocument));
        Executor rejectingExecutor = command -> {
            throw new RejectedExecutionException("queue full");
        };
        DingtalkDocumentTaskScheduler scheduler = new DingtalkDocumentTaskScheduler(
                documentMapper, worker, rejectingExecutor, progressService, Duration.ofSeconds(1));

        scheduler.process("operator-1", "exp_scheduler_rejected", Path.of("E:/exports/job"));

        assertThat(pendingDocument.getStatus()).isEqualTo(DingtalkExportDocumentStatus.FAILED);
        assertThat(pendingDocument.getErrorCode()).isEqualTo(ErrorCode.DINGTALK_EXPORT_FAILED.name());
        assertThat(pendingDocument.getErrorMessage()).contains("queue full");
        verifyNoInteractions(worker);
    }

    private DingtalkExportDocument pendingDocument(Long id, String jobId, String dentryUuid) {
        DingtalkExportDocument document = new DingtalkExportDocument();
        document.setId(id);
        document.setJobId(jobId);
        document.setDentryUuid(dentryUuid);
        document.setStatus(DingtalkExportDocumentStatus.PENDING);
        return document;
    }
}

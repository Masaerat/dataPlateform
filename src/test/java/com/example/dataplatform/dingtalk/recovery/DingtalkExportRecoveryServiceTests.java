package com.example.dataplatform.dingtalk.recovery;

import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportJob;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportJobMapper;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.test.autoconfigure.MybatisTest;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@MybatisTest
class DingtalkExportRecoveryServiceTests {
    @Autowired
    private DingtalkExportJobMapper jobMapper;
    @Autowired
    private DingtalkExportDocumentMapper documentMapper;

    @Test
    void failsInterruptedJobsAndActiveDocumentsWithoutChangingTerminalWork() {
        LocalDateTime cutoff = LocalDateTime.parse("2026-08-07T14:00:00");
        LocalDateTime oldTime = cutoff.minusMinutes(10);
        DingtalkExportJob pendingJob = job("exp_interrupted_pending", DingtalkExportJobStatus.PENDING, oldTime);
        DingtalkExportJob runningJob = job("exp_interrupted_running", DingtalkExportJobStatus.RUNNING, oldTime);
        DingtalkExportJob successJob = job("exp_terminal_success", DingtalkExportJobStatus.SUCCESS, oldTime);
        DingtalkExportJob freshJob = job("exp_fresh_pending", DingtalkExportJobStatus.PENDING,
                cutoff.plusSeconds(1));
        jobMapper.insert(pendingJob);
        jobMapper.insert(runningJob);
        jobMapper.insert(successJob);
        jobMapper.insert(freshJob);

        DingtalkExportDocument pending = document(pendingJob.getJobId(), "doc-pending",
                DingtalkExportDocumentStatus.PENDING, oldTime);
        pending.setLocalPath("E:/stale/pending");
        DingtalkExportDocument completed = document(pendingJob.getJobId(), "doc-success",
                DingtalkExportDocumentStatus.SUCCESS, oldTime);
        DingtalkExportDocument running = document(runningJob.getJobId(), "doc-running",
                DingtalkExportDocumentStatus.RUNNING, oldTime);
        DingtalkExportDocument alreadyFailed = document(runningJob.getJobId(), "doc-failed",
                DingtalkExportDocumentStatus.FAILED, oldTime);
        alreadyFailed.setErrorCode(ErrorCode.DINGTALK_DOWNLOAD_FAILED.name());
        alreadyFailed.setErrorMessage("原始失败");
        DingtalkExportDocument skipped = document(runningJob.getJobId(), "doc-skipped",
                DingtalkExportDocumentStatus.SKIPPED, oldTime);
        DingtalkExportDocument terminalJobPending = document(successJob.getJobId(), "doc-terminal-job",
                DingtalkExportDocumentStatus.PENDING, oldTime);
        DingtalkExportDocument freshPending = document(freshJob.getJobId(), "doc-fresh",
                DingtalkExportDocumentStatus.PENDING, cutoff.plusSeconds(1));
        documentMapper.batchInsert(List.of(
                pending, completed, running, alreadyFailed, skipped, terminalJobPending, freshPending));

        DingtalkExportRecoveryService recoveryService = new DingtalkExportRecoveryService(jobMapper, documentMapper);
        int recovered = recoveryService.failInterruptedJobs(cutoff);

        assertThat(recovered).isEqualTo(2);
        assertInterruptedJob(pendingJob.getJobId(), 2, 1, 1);
        assertInterruptedJob(runningJob.getJobId(), 3, 0, 2);
        assertInterruptedDocument(pendingJob.getJobId(), "doc-pending");
        assertInterruptedDocument(runningJob.getJobId(), "doc-running");
        assertThat(document(pendingJob.getJobId(), "doc-success").getStatus())
                .isEqualTo(DingtalkExportDocumentStatus.SUCCESS);
        assertThat(document(runningJob.getJobId(), "doc-failed").getErrorMessage()).isEqualTo("原始失败");
        assertThat(document(runningJob.getJobId(), "doc-skipped").getStatus())
                .isEqualTo(DingtalkExportDocumentStatus.SKIPPED);
        assertThat(jobMapper.findByJobId(successJob.getJobId()).getStatus()).isEqualTo(DingtalkExportJobStatus.SUCCESS);
        assertThat(document(successJob.getJobId(), "doc-terminal-job").getStatus())
                .isEqualTo(DingtalkExportDocumentStatus.PENDING);
        assertThat(jobMapper.findByJobId(freshJob.getJobId()).getStatus()).isEqualTo(DingtalkExportJobStatus.PENDING);
        assertThat(document(freshJob.getJobId(), "doc-fresh").getStatus())
                .isEqualTo(DingtalkExportDocumentStatus.PENDING);
    }

    private void assertInterruptedJob(String jobId, int total, int exported, int failed) {
        DingtalkExportJob job = jobMapper.findByJobId(jobId);
        assertThat(job.getStatus()).isEqualTo(DingtalkExportJobStatus.FAILED);
        assertThat(job.getTotalDocs()).isEqualTo(total);
        assertThat(job.getExportedDocs()).isEqualTo(exported);
        assertThat(job.getFailedDocs()).isEqualTo(failed);
        assertThat(job.getPendingDocs()).isZero();
        assertThat(job.getRunningDocs()).isZero();
        assertThat(job.getErrorCode()).isEqualTo(ErrorCode.DINGTALK_EXPORT_INTERRUPTED.name());
        assertThat(job.getMessage()).contains("应用重启");
        assertThat(job.getFinishedAt()).isNotNull();
    }

    private void assertInterruptedDocument(String jobId, String dentryUuid) {
        DingtalkExportDocument document = document(jobId, dentryUuid);
        assertThat(document.getStatus()).isEqualTo(DingtalkExportDocumentStatus.FAILED);
        assertThat(document.getLocalPath()).isNull();
        assertThat(document.getErrorCode()).isEqualTo(ErrorCode.DINGTALK_EXPORT_INTERRUPTED.name());
        assertThat(document.getErrorMessage()).contains("应用重启");
        assertThat(document.getFinishedAt()).isNotNull();
    }

    private DingtalkExportDocument document(String jobId, String dentryUuid) {
        return documentMapper.findByJobId(jobId).stream()
                .filter(document -> dentryUuid.equals(document.getDentryUuid()))
                .findFirst()
                .orElseThrow();
    }

    private DingtalkExportJob job(String jobId,
                                  DingtalkExportJobStatus status,
                                  LocalDateTime updatedAt) {
        DingtalkExportJob job = new DingtalkExportJob();
        job.setJobId(jobId);
        job.setOperatorId("operator-1");
        job.setWikiPath("workspace/recovery");
        job.setWorkspaceName("workspace");
        job.setFolderPathJson("[\"recovery\"]");
        job.setIncludeSubfolders(true);
        job.setOutputDirectory("E:/exports/" + jobId);
        job.setStatus(status);
        job.setTotalDocs(0);
        job.setExportedDocs(0);
        job.setFailedDocs(0);
        job.setPendingDocs(0);
        job.setRunningDocs(0);
        job.setMessage("测试任务");
        job.setCreatedAt(updatedAt);
        job.setUpdatedAt(updatedAt);
        if (status == DingtalkExportJobStatus.SUCCESS) {
            job.setFinishedAt(updatedAt.plusMinutes(1));
        }
        return job;
    }

    private DingtalkExportDocument document(String jobId,
                                             String dentryUuid,
                                             DingtalkExportDocumentStatus status,
                                             LocalDateTime updatedAt) {
        DingtalkExportDocument document = new DingtalkExportDocument();
        document.setJobId(jobId);
        document.setDentryUuid(dentryUuid);
        document.setDocName(dentryUuid);
        document.setSourcePathJson("[\"" + dentryUuid + "\"]");
        document.setStatus(status);
        document.setRetryCount(0);
        document.setMaxRetryCount(2);
        document.setCreatedAt(updatedAt);
        document.setUpdatedAt(updatedAt);
        if (status == DingtalkExportDocumentStatus.RUNNING) {
            document.setStartedAt(updatedAt);
        }
        if (status == DingtalkExportDocumentStatus.SUCCESS
                || status == DingtalkExportDocumentStatus.FAILED
                || status == DingtalkExportDocumentStatus.SKIPPED) {
            document.setFinishedAt(updatedAt);
        }
        return document;
    }
}

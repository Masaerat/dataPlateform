package com.example.dataplatform.dingtalk.mapper;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportJob;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.test.autoconfigure.MybatisTest;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@MybatisTest
class DingtalkExportMapperTests {
    @Autowired
    private DingtalkExportJobMapper jobMapper;

    @Autowired
    private DingtalkExportDocumentMapper documentMapper;

    @Test
    void insertsAndReadsJobAndDocuments() {
        LocalDateTime now = LocalDateTime.now();
        DingtalkExportJob job = new DingtalkExportJob();
        job.setJobId("exp_mapper_001");
        job.setOperatorId("operator-1");
        job.setWikiPath("软件部_AI应用/版本资料");
        job.setWorkspaceName("软件部_AI应用");
        job.setFolderPathJson("[\"版本资料\"]");
        job.setIncludeSubfolders(true);
        job.setOutputDirectory("E:/exports/dingtalk/exp_mapper_001");
        job.setStatus(DingtalkExportJobStatus.PENDING);
        job.setTotalDocs(0);
        job.setExportedDocs(0);
        job.setFailedDocs(0);
        job.setPendingDocs(0);
        job.setRunningDocs(0);
        job.setErrorCode("DOCUMENT_DELIVERY_LIMIT_EXCEEDED");
        job.setCreatedAt(now);
        job.setUpdatedAt(now);

        assertThat(jobMapper.insert(job)).isEqualTo(1);
        DingtalkExportJob persistedJob = jobMapper.findByJobId("exp_mapper_001");
        assertThat(persistedJob.getStatus()).isEqualTo(DingtalkExportJobStatus.PENDING);
        assertThat(persistedJob.getErrorCode()).isEqualTo("DOCUMENT_DELIVERY_LIMIT_EXCEEDED");

        persistedJob.setStatus(DingtalkExportJobStatus.FAILED);
        persistedJob.setErrorCode("DOCUMENT_DELIVERY_EXPORT_FAILED");
        persistedJob.setUpdatedAt(now.plusSeconds(1));
        assertThat(jobMapper.updateStatusAndCounts(persistedJob)).isEqualTo(1);
        assertThat(jobMapper.findByJobId("exp_mapper_001").getErrorCode())
                .isEqualTo("DOCUMENT_DELIVERY_EXPORT_FAILED");

        DingtalkExportDocument document = new DingtalkExportDocument();
        document.setJobId("exp_mapper_001");
        document.setDentryUuid("doc-1");
        document.setDocName("文档A");
        document.setSourcePathJson("[\"版本资料\",\"文档A\"]");
        document.setStatus(DingtalkExportDocumentStatus.PENDING);
        document.setRetryCount(0);
        document.setMaxRetryCount(0);
        document.setCreatedAt(now);
        document.setUpdatedAt(now);

        assertThat(documentMapper.batchInsert(List.of(document))).isEqualTo(1);
        assertThat(documentMapper.findByJobIdAndStatus("exp_mapper_001", DingtalkExportDocumentStatus.PENDING)).hasSize(1);
    }

    @Test
    void countsDocumentsGroupedByStatus() {
        LocalDateTime now = LocalDateTime.now();
        DingtalkExportJob job = newJob("exp_mapper_counts", now);
        assertThat(jobMapper.insert(job)).isEqualTo(1);

        assertThat(documentMapper.batchInsert(List.of(
                newDocument("exp_mapper_counts", "doc-pending-1", DingtalkExportDocumentStatus.PENDING, now),
                newDocument("exp_mapper_counts", "doc-pending-2", DingtalkExportDocumentStatus.PENDING, now),
                newDocument("exp_mapper_counts", "doc-running", DingtalkExportDocumentStatus.RUNNING, now),
                newDocument("exp_mapper_counts", "doc-success", DingtalkExportDocumentStatus.SUCCESS, now),
                newDocument("exp_mapper_counts", "doc-failed", DingtalkExportDocumentStatus.FAILED, now),
                newDocument("exp_mapper_counts", "doc-excluded", DingtalkExportDocumentStatus.EXCLUDED, now)
        ))).isEqualTo(6);

        assertThat(documentMapper.countByJobIdGroupByStatus("exp_mapper_counts"))
                .extracting(count -> count.getStatus().name() + ":" + count.getCount())
                .containsExactlyInAnyOrder(
                        "PENDING:2", "RUNNING:1", "SUCCESS:1", "FAILED:1", "EXCLUDED:1");
    }

    @Test
    void countsOnlyActiveJobsForTheRequestedWikiPath() {
        LocalDateTime now = LocalDateTime.now();
        DingtalkExportJob pending = newJob("exp_active_pending", now);
        pending.setWikiPath("workspace/scheduled");
        DingtalkExportJob running = newJob("exp_active_running", now);
        running.setWikiPath("workspace/scheduled");
        running.setStatus(DingtalkExportJobStatus.RUNNING);
        DingtalkExportJob finished = newJob("exp_finished", now);
        finished.setWikiPath("workspace/scheduled");
        finished.setStatus(DingtalkExportJobStatus.SUCCESS);
        DingtalkExportJob staleActive = newJob("exp_stale_active", now.minusHours(3));
        staleActive.setWikiPath("workspace/scheduled");
        DingtalkExportJob otherPath = newJob("exp_other", now);
        otherPath.setWikiPath("workspace/other");

        jobMapper.insert(pending);
        jobMapper.insert(running);
        jobMapper.insert(finished);
        jobMapper.insert(staleActive);
        jobMapper.insert(otherPath);

        LocalDateTime cutoff = now.minusHours(1);
        assertThat(jobMapper.countRecentActiveByWikiPath("workspace/scheduled", cutoff)).isEqualTo(2);
        assertThat(jobMapper.countRecentActiveByWikiPath("workspace/other", cutoff)).isEqualTo(1);
        assertThat(jobMapper.countRecentActiveByWikiPath("workspace/missing", cutoff)).isZero();
    }

    @Test
    void findsOnlyActiveJobsUpdatedBeforeStartupCutoff() {
        LocalDateTime cutoff = LocalDateTime.parse("2026-08-07T14:00:00");
        DingtalkExportJob oldPending = newJob("exp_recovery_pending", cutoff.minusMinutes(2));
        DingtalkExportJob oldRunning = newJob("exp_recovery_running", cutoff.minusMinutes(1));
        oldRunning.setStatus(DingtalkExportJobStatus.RUNNING);
        DingtalkExportJob oldSuccess = newJob("exp_recovery_success", cutoff.minusMinutes(3));
        oldSuccess.setStatus(DingtalkExportJobStatus.SUCCESS);
        DingtalkExportJob atCutoff = newJob("exp_recovery_at_cutoff", cutoff);
        DingtalkExportJob freshPending = newJob("exp_recovery_fresh", cutoff.plusSeconds(1));

        jobMapper.insert(oldPending);
        jobMapper.insert(oldRunning);
        jobMapper.insert(oldSuccess);
        jobMapper.insert(atCutoff);
        jobMapper.insert(freshPending);

        assertThat(jobMapper.findActiveUpdatedBefore(cutoff))
                .extracting(DingtalkExportJob::getJobId)
                .containsExactly("exp_recovery_pending", "exp_recovery_running");
    }

    @Test
    void findsActiveDocumentsStartedBeforeDeadline() {
        LocalDateTime now = LocalDateTime.now();
        DingtalkExportJob job = newJob("exp_mapper_stale", now);
        assertThat(jobMapper.insert(job)).isEqualTo(1);

        DingtalkExportDocument oldRunning = newDocument("exp_mapper_stale", "doc-old-running",
                DingtalkExportDocumentStatus.RUNNING, now.minusHours(3));
        oldRunning.setStartedAt(now.minusHours(3));
        DingtalkExportDocument freshRunning = newDocument("exp_mapper_stale", "doc-fresh-running",
                DingtalkExportDocumentStatus.RUNNING, now);
        freshRunning.setStartedAt(now.minusMinutes(1));
        DingtalkExportDocument oldPending = newDocument("exp_mapper_stale", "doc-old-pending",
                DingtalkExportDocumentStatus.PENDING, now.minusHours(3));
        DingtalkExportDocument oldSuccess = newDocument("exp_mapper_stale", "doc-old-success",
                DingtalkExportDocumentStatus.SUCCESS, now.minusHours(3));

        assertThat(documentMapper.batchInsert(List.of(oldRunning, freshRunning, oldPending, oldSuccess))).isEqualTo(4);

        assertThat(documentMapper.findActiveDocumentsStartedBefore("exp_mapper_stale", now.minusHours(1)))
                .extracting(DingtalkExportDocument::getDentryUuid)
                .containsExactlyInAnyOrder("doc-old-running", "doc-old-pending");
    }

    @Test
    void findsDocumentsByMultipleStatuses() {
        LocalDateTime now = LocalDateTime.now();
        DingtalkExportJob job = newJob("exp_mapper_multi_status", now);
        assertThat(jobMapper.insert(job)).isEqualTo(1);

        assertThat(documentMapper.batchInsert(List.of(
                newDocument("exp_mapper_multi_status", "doc-success", DingtalkExportDocumentStatus.SUCCESS, now),
                newDocument("exp_mapper_multi_status", "doc-skipped", DingtalkExportDocumentStatus.SKIPPED, now),
                newDocument("exp_mapper_multi_status", "doc-failed", DingtalkExportDocumentStatus.FAILED, now),
                newDocument("exp_mapper_multi_status", "doc-excluded", DingtalkExportDocumentStatus.EXCLUDED, now)
        ))).isEqualTo(4);

        assertThat(documentMapper.findByJobIdAndStatuses(
                        "exp_mapper_multi_status",
                        List.of(DingtalkExportDocumentStatus.SUCCESS,
                                DingtalkExportDocumentStatus.SKIPPED,
                                DingtalkExportDocumentStatus.EXCLUDED)
                ))
                .extracting(DingtalkExportDocument::getDentryUuid)
                .containsExactly("doc-success", "doc-skipped", "doc-excluded");
    }

    private DingtalkExportJob newJob(String jobId, LocalDateTime now) {
        DingtalkExportJob job = new DingtalkExportJob();
        job.setJobId(jobId);
        job.setOperatorId("operator-1");
        job.setWikiPath("workspace/folder");
        job.setWorkspaceName("workspace");
        job.setFolderPathJson("[\"folder\"]");
        job.setIncludeSubfolders(true);
        job.setOutputDirectory("E:/exports/dingtalk/" + jobId);
        job.setStatus(DingtalkExportJobStatus.PENDING);
        job.setTotalDocs(0);
        job.setExportedDocs(0);
        job.setFailedDocs(0);
        job.setPendingDocs(0);
        job.setRunningDocs(0);
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        return job;
    }

    private DingtalkExportDocument newDocument(String jobId, String dentryUuid,
                                               DingtalkExportDocumentStatus status, LocalDateTime now) {
        DingtalkExportDocument document = new DingtalkExportDocument();
        document.setJobId(jobId);
        document.setDentryUuid(dentryUuid);
        document.setDocName(dentryUuid);
        document.setSourcePathJson("[\"" + dentryUuid + "\"]");
        document.setStatus(status);
        document.setRetryCount(0);
        document.setMaxRetryCount(0);
        document.setCreatedAt(now);
        document.setUpdatedAt(now);
        return document;
    }
}

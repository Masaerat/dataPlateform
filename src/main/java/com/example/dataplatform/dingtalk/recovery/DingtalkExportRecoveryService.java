package com.example.dataplatform.dingtalk.recovery;

import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportJob;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportJobMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 应用启动时终结上一 JVM 遗留的钉钉导出任务。
 */
@Slf4j
@Service
public class DingtalkExportRecoveryService {
    private static final String INTERRUPTED_MESSAGE = "应用重启，钉钉导出任务已中断，请重新发起。";

    private final DingtalkExportJobMapper jobMapper;
    private final DingtalkExportDocumentMapper documentMapper;

    public DingtalkExportRecoveryService(DingtalkExportJobMapper jobMapper,
                                         DingtalkExportDocumentMapper documentMapper) {
        this.jobMapper = jobMapper;
        this.documentMapper = documentMapper;
    }

    /**
     * 将本次应用启动前仍未终结的导出任务及其活动文档标记为中断失败。
     */
    @Transactional
    public int failInterruptedJobs(LocalDateTime startupCutoff) {
        List<DingtalkExportJob> interruptedJobs = jobMapper.findActiveUpdatedBefore(startupCutoff);
        LocalDateTime finishedAt = LocalDateTime.now();
        int interruptedDocuments = 0;

        for (DingtalkExportJob job : interruptedJobs) {
            List<DingtalkExportDocument> documents = documentMapper.findByJobId(job.getJobId());
            for (DingtalkExportDocument document : documents) {
                if (isActive(document.getStatus())) {
                    failDocument(document, finishedAt);
                    interruptedDocuments++;
                }
            }
            failJob(job, documents, finishedAt);
        }

        if (!interruptedJobs.isEmpty()) {
            log.warn("Failed interrupted DingTalk export jobs during startup, startupCutoff={}, recoveredJobs={}, recoveredDocuments={}",
                    startupCutoff, interruptedJobs.size(), interruptedDocuments);
        }
        return interruptedJobs.size();
    }

    private boolean isActive(DingtalkExportDocumentStatus status) {
        return status == DingtalkExportDocumentStatus.PENDING
                || status == DingtalkExportDocumentStatus.RUNNING;
    }

    private void failDocument(DingtalkExportDocument document, LocalDateTime finishedAt) {
        document.setStatus(DingtalkExportDocumentStatus.FAILED);
        document.setLocalPath(null);
        document.setErrorCode(ErrorCode.DINGTALK_EXPORT_INTERRUPTED.name());
        document.setErrorMessage(INTERRUPTED_MESSAGE);
        document.setFinishedAt(finishedAt);
        document.setUpdatedAt(finishedAt);
        documentMapper.updateProgress(document);
    }

    private void failJob(DingtalkExportJob job,
                         List<DingtalkExportDocument> documents,
                         LocalDateTime finishedAt) {
        int exported = (int) documents.stream()
                .filter(document -> document.getStatus() == DingtalkExportDocumentStatus.SUCCESS)
                .count();
        int failed = (int) documents.stream()
                .filter(document -> document.getStatus() == DingtalkExportDocumentStatus.FAILED)
                .count();

        job.setStatus(DingtalkExportJobStatus.FAILED);
        job.setTotalDocs(documents.size());
        job.setExportedDocs(exported);
        job.setFailedDocs(failed);
        job.setPendingDocs(0);
        job.setRunningDocs(0);
        job.setErrorCode(ErrorCode.DINGTALK_EXPORT_INTERRUPTED.name());
        job.setMessage(INTERRUPTED_MESSAGE);
        job.setFinishedAt(finishedAt);
        job.setUpdatedAt(finishedAt);
        jobMapper.updateStatusAndCounts(job);
    }
}

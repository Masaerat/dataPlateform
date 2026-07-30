package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportJob;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportJobMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.EnumMap;

@Service
public class DingtalkExportProgressService {
    private final DingtalkExportJobMapper jobMapper;
    private final DingtalkExportDocumentMapper documentMapper;

    public DingtalkExportProgressService(DingtalkExportJobMapper jobMapper,
                                         DingtalkExportDocumentMapper documentMapper) {
        this.jobMapper = jobMapper;
        this.documentMapper = documentMapper;
    }

    public void refreshCounts(String jobId) {
        DingtalkExportJob job = jobMapper.findByJobId(jobId);
        if (job == null) {
            return;
        }

        EnumMap<DingtalkExportDocumentStatus, Integer> counts = new EnumMap<>(DingtalkExportDocumentStatus.class);
        for (var count : documentMapper.countByJobIdGroupByStatus(jobId)) {
            counts.put(count.getStatus(), count.getCount());
        }

        int pending = counts.getOrDefault(DingtalkExportDocumentStatus.PENDING, 0);
        int running = counts.getOrDefault(DingtalkExportDocumentStatus.RUNNING, 0);
        int success = counts.getOrDefault(DingtalkExportDocumentStatus.SUCCESS, 0);
        int failed = counts.getOrDefault(DingtalkExportDocumentStatus.FAILED, 0);

        job.setPendingDocs(pending);
        job.setRunningDocs(running);
        job.setExportedDocs(success);
        job.setFailedDocs(failed);
        job.setTotalDocs(pending + running + success + failed
                + counts.getOrDefault(DingtalkExportDocumentStatus.SKIPPED, 0));
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.updateStatusAndCounts(job);
    }
}

package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportJob;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportJobMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.EnumMap;

/**
 * 汇总文档明细状态并回写导出任务进度。
 */
@Service
public class DingtalkExportProgressService {
    private final DingtalkExportJobMapper jobMapper;
    private final DingtalkExportDocumentMapper documentMapper;

    /**
     * 创建 DingtalkExportProgressService 实例并注入所需依赖。
     */
    public DingtalkExportProgressService(DingtalkExportJobMapper jobMapper,
                                         DingtalkExportDocumentMapper documentMapper) {
        this.jobMapper = jobMapper;
        this.documentMapper = documentMapper;
    }

    /**
     * 按文档明细状态重新计算任务的成功、失败、待处理和运行中数量。
     */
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
                + counts.getOrDefault(DingtalkExportDocumentStatus.SKIPPED, 0)
                + counts.getOrDefault(DingtalkExportDocumentStatus.EXCLUDED, 0));
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.updateStatusAndCounts(job);
    }
}

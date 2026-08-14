package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportJob;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import com.example.dataplatform.dingtalk.domain.internal.DingtalkDocumentStatusCount;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportJobMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DingtalkExportProgressServiceTests {
    @Mock
    private DingtalkExportJobMapper jobMapper;
    @Mock
    private DingtalkExportDocumentMapper documentMapper;

    @Test
    void refreshCountsUpdatesJobCountersFromDocumentStatusAggregation() {
        DingtalkExportJob job = new DingtalkExportJob();
        job.setJobId("exp_progress_001");
        job.setStatus(DingtalkExportJobStatus.RUNNING);
        job.setMessage("Documents collected");

        when(jobMapper.findByJobId("exp_progress_001")).thenReturn(job);
        when(documentMapper.countByJobIdGroupByStatus("exp_progress_001")).thenReturn(List.of(
                new DingtalkDocumentStatusCount(DingtalkExportDocumentStatus.PENDING, 2),
                new DingtalkDocumentStatusCount(DingtalkExportDocumentStatus.RUNNING, 1),
                new DingtalkDocumentStatusCount(DingtalkExportDocumentStatus.SUCCESS, 3),
                new DingtalkDocumentStatusCount(DingtalkExportDocumentStatus.FAILED, 1),
                new DingtalkDocumentStatusCount(DingtalkExportDocumentStatus.EXCLUDED, 2)
        ));

        DingtalkExportProgressService progressService = new DingtalkExportProgressService(jobMapper, documentMapper);
        progressService.refreshCounts("exp_progress_001");

        ArgumentCaptor<DingtalkExportJob> updatedJob = ArgumentCaptor.forClass(DingtalkExportJob.class);
        verify(jobMapper).updateStatusAndCounts(updatedJob.capture());
        assertThat(updatedJob.getValue().getStatus()).isEqualTo(DingtalkExportJobStatus.RUNNING);
        assertThat(updatedJob.getValue().getPendingDocs()).isEqualTo(2);
        assertThat(updatedJob.getValue().getRunningDocs()).isEqualTo(1);
        assertThat(updatedJob.getValue().getExportedDocs()).isEqualTo(3);
        assertThat(updatedJob.getValue().getFailedDocs()).isEqualTo(1);
        assertThat(updatedJob.getValue().getTotalDocs()).isEqualTo(9);
        assertThat(updatedJob.getValue().getUpdatedAt()).isNotNull();
    }
}

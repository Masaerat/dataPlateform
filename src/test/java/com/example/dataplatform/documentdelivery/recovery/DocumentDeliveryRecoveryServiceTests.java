package com.example.dataplatform.documentdelivery.recovery;

import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.documentdelivery.domain.entity.DocumentDeliveryJob;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentDeliveryStatus;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentRefreshPolicy;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;
import com.example.dataplatform.documentdelivery.mapper.DocumentDeliveryJobMapper;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.test.autoconfigure.MybatisTest;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@MybatisTest
class DocumentDeliveryRecoveryServiceTests {
    @Autowired
    private DocumentDeliveryJobMapper mapper;

    @Test
    void failsOnlyStaleNonTerminalJobsAfterApplicationRestart() {
        LocalDateTime oldTime = LocalDateTime.parse("2026-08-04T10:00:00");
        mapper.insert(job("del-pending", DocumentDeliveryStatus.PENDING, oldTime));
        mapper.insert(job("del-resolving", DocumentDeliveryStatus.RESOLVING, oldTime));
        mapper.insert(job("del-exporting", DocumentDeliveryStatus.EXPORTING, oldTime));
        mapper.insert(job("del-packaging", DocumentDeliveryStatus.PACKAGING, oldTime));
        mapper.insert(job("del-success", DocumentDeliveryStatus.SUCCESS, oldTime));
        mapper.insert(job("del-fresh", DocumentDeliveryStatus.PENDING,
                LocalDateTime.parse("2026-08-04T11:00:01")));
        mapper.insert(job("del-at-cutoff", DocumentDeliveryStatus.PENDING,
                LocalDateTime.parse("2026-08-04T11:00:00")));

        DocumentDeliveryRecoveryService recoveryService = new DocumentDeliveryRecoveryService(mapper);
        int recovered = recoveryService.failInterruptedJobs(LocalDateTime.parse("2026-08-04T11:00:00"));

        assertThat(recovered).isEqualTo(4);
        assertInterrupted("del-pending");
        assertInterrupted("del-resolving");
        assertInterrupted("del-exporting");
        assertInterrupted("del-packaging");
        assertThat(mapper.findByDeliveryId("del-success").getStatus())
                .isEqualTo(DocumentDeliveryStatus.SUCCESS);
        assertThat(mapper.findByDeliveryId("del-fresh").getStatus())
                .isEqualTo(DocumentDeliveryStatus.PENDING);
        assertThat(mapper.findByDeliveryId("del-at-cutoff").getStatus())
                .isEqualTo(DocumentDeliveryStatus.PENDING);
    }

    @Test
    void runnerUsesConfiguredJobTimeoutAsRecoveryThreshold() {
        DocumentDeliveryRecoveryService recoveryService = mock(DocumentDeliveryRecoveryService.class);
        DingtalkExportProperties properties = new DingtalkExportProperties();
        properties.setJobTimeoutSeconds(120);
        DocumentDeliveryRecoveryRunner runner = new DocumentDeliveryRecoveryRunner(recoveryService, properties);
        LocalDateTime before = LocalDateTime.now().minusSeconds(120);

        runner.run(null);

        LocalDateTime after = LocalDateTime.now().minusSeconds(120);
        verify(recoveryService).failInterruptedJobs(argThat(cutoff ->
                !cutoff.isBefore(before) && !cutoff.isAfter(after)));
    }

    private void assertInterrupted(String deliveryId) {
        DocumentDeliveryJob job = mapper.findByDeliveryId(deliveryId);
        assertThat(job.getStatus()).isEqualTo(DocumentDeliveryStatus.FAILED);
        assertThat(job.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_INTERRUPTED.name());
        assertThat(job.getErrorMessage()).contains("应用重启");
        assertThat(job.getFinishedAt()).isNotNull();
    }

    private DocumentDeliveryJob job(String deliveryId,
                                    DocumentDeliveryStatus status,
                                    LocalDateTime updatedAt) {
        DocumentDeliveryJob job = new DocumentDeliveryJob();
        job.setDeliveryId(deliveryId);
        job.setSourceType(DocumentSourceType.DINGTALK_WIKI);
        job.setSourcePath("知识库/目录A");
        job.setIncludeSubfolders(true);
        job.setRefreshPolicy(DocumentRefreshPolicy.REFRESH_IF_STALE);
        job.setStatus(status);
        job.setTotalDocs(0);
        job.setExportedDocs(0);
        job.setFailedDocs(0);
        job.setMessage("测试任务");
        job.setCreatedAt(updatedAt);
        job.setUpdatedAt(updatedAt);
        if (status == DocumentDeliveryStatus.SUCCESS) {
            job.setFinishedAt(updatedAt.plusMinutes(1));
        }
        return job;
    }
}

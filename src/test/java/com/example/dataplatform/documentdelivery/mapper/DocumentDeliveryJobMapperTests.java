package com.example.dataplatform.documentdelivery.mapper;

import com.example.dataplatform.documentdelivery.domain.entity.DocumentDeliveryJob;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentDeliveryStatus;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentRefreshPolicy;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.test.autoconfigure.MybatisTest;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@MybatisTest
class DocumentDeliveryJobMapperTests {
    @Autowired
    private DocumentDeliveryJobMapper mapper;

    @Test
    void insertsFindsAndUpdatesDeliveryJob() {
        LocalDateTime now = LocalDateTime.now();
        DocumentDeliveryJob job = new DocumentDeliveryJob();
        job.setDeliveryId("del_mapper_001");
        job.setSourceType(DocumentSourceType.DINGTALK_WIKI);
        job.setSourcePath("知识库/目录A");
        job.setIncludeSubfolders(true);
        job.setRefreshPolicy(DocumentRefreshPolicy.REFRESH_IF_STALE);
        job.setStatus(DocumentDeliveryStatus.PENDING);
        job.setTotalDocs(0);
        job.setExportedDocs(0);
        job.setFailedDocs(0);
        job.setMessage("文档交付任务已创建。");
        job.setCreatedAt(now);
        job.setUpdatedAt(now);

        assertThat(mapper.insert(job)).isEqualTo(1);

        DocumentDeliveryJob found = mapper.findByDeliveryId("del_mapper_001");
        assertThat(found.getSourcePath()).isEqualTo("知识库/目录A");
        assertThat(found.getStatus()).isEqualTo(DocumentDeliveryStatus.PENDING);

        job.setStatus(DocumentDeliveryStatus.SUCCESS);
        job.setExportJobId("exp_mapper_001");
        job.setPackagePath("E:/exports/dingtalk/.packages/del_mapper_001.zip");
        job.setPackageSizeBytes(128L);
        job.setTotalDocs(2);
        job.setExportedDocs(2);
        job.setFailedDocs(0);
        job.setFinishedAt(now.plusSeconds(1));
        job.setUpdatedAt(now.plusSeconds(1));

        assertThat(mapper.update(job)).isEqualTo(1);
        DocumentDeliveryJob updated = mapper.findByDeliveryId("del_mapper_001");
        assertThat(updated.getStatus()).isEqualTo(DocumentDeliveryStatus.SUCCESS);
        assertThat(updated.getExportJobId()).isEqualTo("exp_mapper_001");
        assertThat(updated.getPackageSizeBytes()).isEqualTo(128L);
    }
}

package com.example.dataplatform.documentdelivery.domain.vo;

import com.example.dataplatform.documentdelivery.domain.enums.DocumentDeliveryStatus;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 查询文档交付任务时返回的任务状态和下载信息。
 */
@Data
public class DocumentDeliveryJobResponse {
    private String deliveryId;
    private DocumentDeliveryStatus status;
    private String path;
    private DocumentSourceType sourceType;
    private String exportJobId;
    private String packagePath;
    private Long packageSizeBytes;
    private String downloadUrl;
    private Integer totalDocs;
    private Integer exportedDocs;
    private Integer failedDocs;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime expiresAt;
    private String message;
}

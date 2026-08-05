package com.example.dataplatform.documentdelivery.domain.entity;

import com.example.dataplatform.documentdelivery.domain.enums.DocumentDeliveryStatus;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentRefreshPolicy;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文档交付任务的持久化记录。
 */
@Data
public class DocumentDeliveryJob {
    private Long id;
    private String deliveryId;
    private String clientId;
    private String idempotencyKey;
    private String requestFingerprint;
    private DocumentSourceType sourceType;
    private String sourcePath;
    private Boolean includeSubfolders;
    private DocumentRefreshPolicy refreshPolicy;
    private DocumentDeliveryStatus status;
    private String exportJobId;
    private String packagePath;
    private Long packageSizeBytes;
    private Integer totalDocs;
    private Integer exportedDocs;
    private Integer failedDocs;
    private String message;
    private String errorCode;
    private String errorMessage;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime expiresAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

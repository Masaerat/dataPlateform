package com.example.dataplatform.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 文档交付包生命周期和容量限制配置。
 */
@Data
@ConfigurationProperties(prefix = "document-delivery")
public class DocumentDeliveryProperties {
    private int packageRetentionHours = 24;
    private int cleanupIntervalMinutes = 30;
    private int maxDocumentsPerJob = 1000;
    private long maxPackageSizeBytes = 1073741824L;
    private long maxAttachmentSizeBytes = 104857600L;
}

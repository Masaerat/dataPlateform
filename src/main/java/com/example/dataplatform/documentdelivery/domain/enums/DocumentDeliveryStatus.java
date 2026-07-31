package com.example.dataplatform.documentdelivery.domain.enums;

/**
 * 文档交付任务的执行状态。
 */
public enum DocumentDeliveryStatus {
    PENDING,
    RESOLVING,
    EXPORTING,
    PACKAGING,
    SUCCESS,
    FAILED,
    EXPIRED
}

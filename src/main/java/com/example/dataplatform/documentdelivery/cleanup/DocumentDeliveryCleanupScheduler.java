package com.example.dataplatform.documentdelivery.cleanup;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

/**
 * 按配置周期触发交付包生命周期清理。
 */
@Component
public class DocumentDeliveryCleanupScheduler {
    private final DocumentDeliveryCleanupService cleanupService;

    public DocumentDeliveryCleanupScheduler(DocumentDeliveryCleanupService cleanupService) {
        this.cleanupService = cleanupService;
    }

    @Scheduled(fixedDelayString = "${document-delivery.cleanup-interval-minutes:30}", timeUnit = TimeUnit.MINUTES)
    public void cleanupExpired() {
        cleanupService.cleanupExpired(LocalDateTime.now());
    }
}

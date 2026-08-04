package com.example.dataplatform.documentdelivery.recovery;

import com.example.dataplatform.config.DingtalkExportProperties;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 应用启动完成后执行一次文档交付任务恢复对账。
 */
@Component
public class DocumentDeliveryRecoveryRunner implements ApplicationRunner {
    private final DocumentDeliveryRecoveryService recoveryService;
    private final DingtalkExportProperties properties;

    public DocumentDeliveryRecoveryRunner(DocumentDeliveryRecoveryService recoveryService,
                                          DingtalkExportProperties properties) {
        this.recoveryService = recoveryService;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        long recoveryThresholdSeconds = Math.max(1, properties.getJobTimeoutSeconds());
        recoveryService.failInterruptedJobs(LocalDateTime.now().minusSeconds(recoveryThresholdSeconds));
    }
}

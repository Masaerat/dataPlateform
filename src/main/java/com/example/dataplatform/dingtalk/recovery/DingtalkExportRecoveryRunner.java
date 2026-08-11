package com.example.dataplatform.dingtalk.recovery;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 应用启动后执行一次钉钉导出任务恢复对账。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class DingtalkExportRecoveryRunner implements ApplicationRunner {
    private final DingtalkExportRecoveryService recoveryService;
    private final LocalDateTime startupCutoff;

    public DingtalkExportRecoveryRunner(DingtalkExportRecoveryService recoveryService) {
        this.recoveryService = recoveryService;
        this.startupCutoff = LocalDateTime.now();
    }

    @Override
    public void run(ApplicationArguments args) {
        recoveryService.failInterruptedJobs(startupCutoff);
    }
}

package com.example.dataplatform.scheduledsync;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 按配置的 Cron 和时区触发钉钉文档同步。
 */
@Component
@ConditionalOnProperty(prefix = "dingtalk.scheduled-sync", name = "enabled", havingValue = "true")
public class DingtalkScheduledSyncScheduler {
    private final DingtalkScheduledSyncService syncService;

    public DingtalkScheduledSyncScheduler(DingtalkScheduledSyncService syncService) {
        this.syncService = syncService;
    }

    @Scheduled(
            cron = "${dingtalk.scheduled-sync.cron:0 0 2 * * *}",
            zone = "${dingtalk.scheduled-sync.zone:Asia/Shanghai}"
    )
    public void trigger() {
        syncService.synchronizeConfiguredPaths();
    }
}

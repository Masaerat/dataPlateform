package com.example.dataplatform.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 钉钉文档定时同步的外部化配置。
 */
@Data
@ConfigurationProperties(prefix = "dingtalk.scheduled-sync")
public class DingtalkScheduledSyncProperties {
    private boolean enabled;
    private String cron = "0 0 2 * * *";
    private String zone = "Asia/Shanghai";
    private List<String> wikiPaths = new ArrayList<>();
    private boolean includeSubfolders = true;
    private String outputDirectory;
}

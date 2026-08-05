package com.example.dataplatform.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 钉钉导出功能的外部化配置项。
 */
@Data
@ConfigurationProperties(prefix = "dingtalk.export")
public class DingtalkExportProperties {
    private String appKey;
    private String appSecret;
    private String operatorId;
    private int jobConcurrency = 2;
    private int exportConcurrency = 3;
    private int exportPollIntervalSeconds = 2;
    private int exportPollTimeoutSeconds = 300;
    private int httpConnectTimeoutSeconds = 10;
    private int httpReadTimeoutSeconds = 120;
    private int exportMaxRetryCount = 2;
    private int retryInitialDelaySeconds = 3;
    private int retryMaxDelaySeconds = 30;
    private int documentTimeoutSeconds = 600;
    private int jobTimeoutSeconds = 7200;
    private Set<String> allowedDownloadHosts = new LinkedHashSet<>();
    private long maxAttachmentSizeBytes = 104857600L;
    private String tempDirectory = System.getProperty("java.io.tmpdir") + "/data-platform-dingtalk";
    private String deliveryOutputDirectory = System.getProperty("java.io.tmpdir") + "/data-platform-document-delivery";
}

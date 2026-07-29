package com.example.dataplatform.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "dingtalk.export")
public class DingtalkExportProperties {
    private String appKey;
    private String appSecret;
    private String operatorId;
    private int exportConcurrency = 3;
    private int exportPollIntervalSeconds = 2;
    private int exportPollTimeoutSeconds = 300;
    private int exportMaxRetryCount = 0;
    private String tempDirectory = System.getProperty("java.io.tmpdir") + "/data-platform-dingtalk";
}

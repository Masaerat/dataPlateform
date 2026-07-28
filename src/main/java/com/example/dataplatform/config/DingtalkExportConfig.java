package com.example.dataplatform.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

@Configuration
@EnableConfigurationProperties(DingtalkExportProperties.class)
public class DingtalkExportConfig {
    @Bean(name = "dingtalkExportExecutor")
    public Executor dingtalkExportExecutor(DingtalkExportProperties properties) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(properties.getExportConcurrency());
        executor.setMaxPoolSize(properties.getExportConcurrency());
        executor.setQueueCapacity(1000);
        executor.setThreadNamePrefix("dingtalk-export-");
        executor.initialize();
        return executor;
    }
}

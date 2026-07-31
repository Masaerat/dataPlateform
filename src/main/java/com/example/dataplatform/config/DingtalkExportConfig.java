package com.example.dataplatform.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

@Configuration
@EnableConfigurationProperties(DingtalkExportProperties.class)
public class DingtalkExportConfig {
    @Bean(name = "dingtalkJobExecutor")
    public Executor dingtalkJobExecutor(DingtalkExportProperties properties) {
        return newExecutor(properties.getJobConcurrency(), "dingtalk-job-");
    }

    @Bean(name = "dingtalkDocumentExecutor")
    public Executor dingtalkDocumentExecutor(DingtalkExportProperties properties) {
        return newExecutor(properties.getExportConcurrency(), "dingtalk-document-");
    }

    @Bean(name = "documentDeliveryExecutor")
    public Executor documentDeliveryExecutor() {
        return newExecutor(2, "document-delivery-");
    }

    private Executor newExecutor(int concurrency, String threadNamePrefix) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(concurrency);
        executor.setMaxPoolSize(concurrency);
        executor.setQueueCapacity(1000);
        executor.setThreadNamePrefix(threadNamePrefix);
        executor.initialize();
        return executor;
    }
}

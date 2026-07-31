package com.example.dataplatform.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

/**
 * 钉钉导出和文档交付相关线程池配置。
 */
@Configuration
@EnableConfigurationProperties(DingtalkExportProperties.class)
public class DingtalkExportConfig {
    /**
     * 创建钉钉导出任务编排线程池。
     */
    @Bean(name = "dingtalkJobExecutor")
    public Executor dingtalkJobExecutor(DingtalkExportProperties properties) {
        return newExecutor(properties.getJobConcurrency(), "dingtalk-job-");
    }

    /**
     * 创建单篇钉钉文档导出的线程池。
     */
    @Bean(name = "dingtalkDocumentExecutor")
    public Executor dingtalkDocumentExecutor(DingtalkExportProperties properties) {
        return newExecutor(properties.getExportConcurrency(), "dingtalk-document-");
    }

    /**
     * 创建文档交付异步任务线程池。
     */
    @Bean(name = "documentDeliveryExecutor")
    public Executor documentDeliveryExecutor() {
        return newExecutor(2, "document-delivery-");
    }

    /**
     * 按指定并发数和线程名前缀创建线程池。
     */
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

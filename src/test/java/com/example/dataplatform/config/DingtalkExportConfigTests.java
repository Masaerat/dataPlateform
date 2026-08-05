package com.example.dataplatform.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;

class DingtalkExportConfigTests {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(DingtalkExportConfig.class)
            .withPropertyValues(
                    "dingtalk.export.job-concurrency=2",
                    "dingtalk.export.export-concurrency=3",
                    "dingtalk.export.allowed-download-hosts=download-a.example.com,download-b.example.com",
                    "dingtalk.export.max-attachment-size-bytes=2048"
            );

    @Test
    void registersSeparateExecutorsForJobsAndDocuments() {
        contextRunner.run(context -> {
            assertThat(context).hasBean("dingtalkJobExecutor");
            assertThat(context).hasBean("dingtalkDocumentExecutor");

            Executor jobExecutor = context.getBean("dingtalkJobExecutor", Executor.class);
            Executor documentExecutor = context.getBean("dingtalkDocumentExecutor", Executor.class);

            assertThat(jobExecutor).isNotSameAs(documentExecutor);
            assertThat(context.getBean(DingtalkExportProperties.class).getJobConcurrency()).isEqualTo(2);
            assertThat(context.getBean(DingtalkExportProperties.class).getExportConcurrency()).isEqualTo(3);
            assertThat(context.getBean(DingtalkExportProperties.class).getAllowedDownloadHosts())
                    .containsExactly("download-a.example.com", "download-b.example.com");
            assertThat(context.getBean(DingtalkExportProperties.class).getMaxAttachmentSizeBytes()).isEqualTo(2048);
        });
    }
}

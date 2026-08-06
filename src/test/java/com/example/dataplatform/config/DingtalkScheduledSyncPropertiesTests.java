package com.example.dataplatform.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class DingtalkScheduledSyncPropertiesTests {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfiguration.class);

    @Test
    void bindsCronZonePathsAndExportOptions() {
        contextRunner.withPropertyValues(
                "dingtalk.scheduled-sync.enabled=true",
                "dingtalk.scheduled-sync.cron=0 30 1,13 * * *",
                "dingtalk.scheduled-sync.zone=Asia/Shanghai",
                "dingtalk.scheduled-sync.wiki-paths=Wiki A/Folder,Wiki B/Folder",
                "dingtalk.scheduled-sync.include-subfolders=false",
                "dingtalk.scheduled-sync.output-directory=E:/scheduled-exports"
        ).run(context -> {
            DingtalkScheduledSyncProperties properties = context.getBean(DingtalkScheduledSyncProperties.class);
            assertThat(properties.isEnabled()).isTrue();
            assertThat(properties.getCron()).isEqualTo("0 30 1,13 * * *");
            assertThat(properties.getZone()).isEqualTo("Asia/Shanghai");
            assertThat(properties.getWikiPaths()).containsExactly("Wiki A/Folder", "Wiki B/Folder");
            assertThat(properties.isIncludeSubfolders()).isFalse();
            assertThat(properties.getOutputDirectory()).isEqualTo("E:/scheduled-exports");
        });
    }

    @Test
    void usesSafeDisabledDefaults() {
        contextRunner.run(context -> {
            DingtalkScheduledSyncProperties properties = context.getBean(DingtalkScheduledSyncProperties.class);
            assertThat(properties.isEnabled()).isFalse();
            assertThat(properties.getCron()).isEqualTo("0 0 2 * * *");
            assertThat(properties.getZone()).isEqualTo("Asia/Shanghai");
            assertThat(properties.getWikiPaths()).isEmpty();
            assertThat(properties.isIncludeSubfolders()).isTrue();
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(DingtalkScheduledSyncProperties.class)
    static class TestConfiguration {
    }
}

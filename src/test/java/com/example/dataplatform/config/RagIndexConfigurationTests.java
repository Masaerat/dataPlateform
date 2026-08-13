package com.example.dataplatform.config;

import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class RagIndexConfigurationTests {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(RagIndexConfiguration.class)
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    void keepsIndexDisabledWithPortableRelativeDefault() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(RagLuceneIndexPublisher.class);
            RagIndexProperties properties = context.getBean(RagIndexProperties.class);
            assertThat(properties.isEnabled()).isFalse();
            assertThat(properties.getRootDirectory()).isEqualTo(Path.of("data", "rag-index"));
            assertThat(properties.getRootDirectory().isAbsolute()).isFalse();
        });
    }

    @Test
    void bindsDeploymentDirectoryAndCreatesPublisherWhenEnabled() {
        contextRunner.withPropertyValues(
                "rag.index.enabled=true",
                "rag.index.root-directory=target/deployment-rag-index"
        ).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(RagLuceneIndexPublisher.class);
            assertThat(context.getBean(RagIndexProperties.class).getRootDirectory())
                    .isEqualTo(Path.of("target", "deployment-rag-index"));
        });
    }
}

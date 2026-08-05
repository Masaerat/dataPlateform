package com.example.dataplatform.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ApplicationDatasourceConfigurationTests {
    @Test
    void applicationYamlBindsDatasourceCredentialsFromEnvironmentVariables() throws Exception {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test-environment", Map.of(
                "DB_USERNAME", "delivery_test_user",
                "DB_PASSWORD", "delivery_test_password"
        )));
        environment.getPropertySources().addLast(new YamlPropertySourceLoader()
                .load("application.yml", new ClassPathResource("application.yml")).getFirst());

        assertThat(environment.getProperty("spring.datasource.username")).isEqualTo("delivery_test_user");
        assertThat(environment.getProperty("spring.datasource.password")).isEqualTo("delivery_test_password");
    }
}

package com.example.dataplatform.config;

import com.example.dataplatform.rag.component.BgeM3TokenCounter;
import com.example.dataplatform.rag.component.RagTokenCounter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RagTokenizationProperties.class)
public class RagTokenizationConfiguration {
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "rag.tokenization", name = "enabled", havingValue = "true")
    public RagTokenCounter ragTokenCounter(RagTokenizationProperties properties) {
        return new BgeM3TokenCounter(properties);
    }
}

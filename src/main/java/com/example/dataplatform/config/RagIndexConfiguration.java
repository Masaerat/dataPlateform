package com.example.dataplatform.config;

import com.example.dataplatform.rag.index.RagLuceneIndexPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RagIndexProperties.class)
public class RagIndexConfiguration {
    @Bean
    @ConditionalOnProperty(prefix = "rag.index", name = "enabled", havingValue = "true")
    public RagLuceneIndexPublisher ragLuceneIndexPublisher(RagIndexProperties properties,
                                                           ObjectMapper objectMapper) {
        return new RagLuceneIndexPublisher(properties, objectMapper);
    }
}

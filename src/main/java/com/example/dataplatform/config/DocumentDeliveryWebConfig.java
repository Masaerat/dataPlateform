package com.example.dataplatform.config;

import com.example.dataplatform.documentdelivery.security.ClientApiKeyVerifier;
import com.example.dataplatform.documentdelivery.security.ClientAuthenticationFilter;
import com.example.dataplatform.documentdelivery.security.DocumentDeliveryClientMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 文档交付对外接口的客户端鉴权配置。
 */
@Configuration
public class DocumentDeliveryWebConfig {
    @Bean
    public ClientApiKeyVerifier clientApiKeyVerifier() {
        return new ClientApiKeyVerifier();
    }

    @Bean
    public ClientAuthenticationFilter clientAuthenticationFilter(
            DocumentDeliveryClientMapper clientMapper,
            ClientApiKeyVerifier apiKeyVerifier,
            ObjectMapper objectMapper) {
        return new ClientAuthenticationFilter(clientMapper, apiKeyVerifier, objectMapper);
    }

    @Bean
    public FilterRegistrationBean<ClientAuthenticationFilter> documentDeliveryAuthenticationRegistration(
            ClientAuthenticationFilter filter) {
        FilterRegistrationBean<ClientAuthenticationFilter> registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns("/api/document-deliveries", "/api/document-deliveries/*");
        registration.setOrder(1);
        return registration;
    }
}

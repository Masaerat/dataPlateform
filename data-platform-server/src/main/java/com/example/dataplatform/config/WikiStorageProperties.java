package com.example.dataplatform.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "wiki.storage")
public record WikiStorageProperties(String rootPath) {
}

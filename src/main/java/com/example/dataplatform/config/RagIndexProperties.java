package com.example.dataplatform.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

@Data
@ConfigurationProperties(prefix = "rag.index")
public class RagIndexProperties {
    private boolean enabled;
    private Path rootDirectory = Path.of("data", "rag-index");
}

package com.example.dataplatform.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

@Data
@ConfigurationProperties(prefix = "rag.tokenization")
public class RagTokenizationProperties {
    public static final String BGE_M3_TOKENIZER_SHA256 =
            "21106b6d7dab2952c1d496fb21d5dc9db75c28ed361a05f5020bbba27810dd08";

    private boolean enabled;
    private String model = "bge-m3";
    private Path tokenizerPath = Path.of(".rag-models", "bge-m3", "tokenizer.json");
    private String expectedSha256 = BGE_M3_TOKENIZER_SHA256;
    private int maxContextTokens = 8192;
}

package com.example.dataplatform.documentdelivery.security;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 外部调用系统的文档交付访问凭证。
 */
@Data
public class DocumentDeliveryClient {
    private Long id;
    private String clientId;
    private String clientName;
    private String apiKeyHash;
    private Boolean enabled;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

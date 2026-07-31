package com.example.dataplatform.documentdelivery.domain.dto;

import com.example.dataplatform.documentdelivery.domain.enums.DocumentRefreshPolicy;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 创建文档交付任务的请求参数。
 */
@Data
public class DocumentDeliveryCreateRequest {
    @NotBlank
    private String path;

    private Boolean includeSubfolders = true;

    private DocumentRefreshPolicy refreshPolicy = DocumentRefreshPolicy.REFRESH_IF_STALE;
}

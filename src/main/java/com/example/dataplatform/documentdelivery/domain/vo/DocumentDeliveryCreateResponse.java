package com.example.dataplatform.documentdelivery.domain.vo;

import com.example.dataplatform.documentdelivery.domain.enums.DocumentDeliveryStatus;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;
import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 创建文档交付任务后的响应结果。
 */
@Data
@AllArgsConstructor
public class DocumentDeliveryCreateResponse {
    private String deliveryId;
    private DocumentDeliveryStatus status;
    private String path;
    private DocumentSourceType sourceType;
    private String downloadUrl;
    private String message;
}

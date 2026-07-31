package com.example.dataplatform.documentdelivery.domain.vo;

import com.example.dataplatform.documentdelivery.domain.enums.DocumentDeliveryStatus;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;
import lombok.AllArgsConstructor;
import lombok.Data;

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

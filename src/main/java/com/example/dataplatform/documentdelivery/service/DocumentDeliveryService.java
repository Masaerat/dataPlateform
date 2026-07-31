package com.example.dataplatform.documentdelivery.service;

import com.example.dataplatform.documentdelivery.domain.dto.DocumentDeliveryCreateRequest;
import com.example.dataplatform.documentdelivery.domain.internal.DocumentDeliveryDownload;
import com.example.dataplatform.documentdelivery.domain.vo.DocumentDeliveryCreateResponse;
import com.example.dataplatform.documentdelivery.domain.vo.DocumentDeliveryJobResponse;

public interface DocumentDeliveryService {
    DocumentDeliveryCreateResponse create(DocumentDeliveryCreateRequest request);

    DocumentDeliveryJobResponse get(String deliveryId);

    DocumentDeliveryDownload download(String deliveryId);
}

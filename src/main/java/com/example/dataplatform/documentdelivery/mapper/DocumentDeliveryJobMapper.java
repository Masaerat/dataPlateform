package com.example.dataplatform.documentdelivery.mapper;

import com.example.dataplatform.documentdelivery.domain.entity.DocumentDeliveryJob;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface DocumentDeliveryJobMapper {
    int insert(DocumentDeliveryJob job);

    DocumentDeliveryJob findByDeliveryId(String deliveryId);

    int update(DocumentDeliveryJob job);
}

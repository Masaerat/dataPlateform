package com.example.dataplatform.documentdelivery.mapper;

import com.example.dataplatform.documentdelivery.domain.entity.DocumentDeliveryJob;
import org.apache.ibatis.annotations.Mapper;

/**
 * 文档交付任务表的数据访问接口。
 */
@Mapper
public interface DocumentDeliveryJobMapper {
    int insert(DocumentDeliveryJob job);

    DocumentDeliveryJob findByDeliveryId(String deliveryId);

    int update(DocumentDeliveryJob job);
}

package com.example.dataplatform.documentdelivery.mapper;

import com.example.dataplatform.documentdelivery.domain.entity.DocumentDeliveryJob;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 文档交付任务表的数据访问接口。
 */
@Mapper
public interface DocumentDeliveryJobMapper {
    int insert(DocumentDeliveryJob job);

    DocumentDeliveryJob findByDeliveryIdAndClientId(@Param("deliveryId") String deliveryId,
                                                    @Param("clientId") String clientId);

    DocumentDeliveryJob findByClientIdAndIdempotencyKey(@Param("clientId") String clientId,
                                                        @Param("idempotencyKey") String idempotencyKey);

    int update(DocumentDeliveryJob job);

    int failNonTerminalJobsUpdatedBefore(@Param("cutoff") LocalDateTime cutoff,
                                         @Param("errorCode") String errorCode,
                                         @Param("message") String message,
                                         @Param("finishedAt") LocalDateTime finishedAt);
}

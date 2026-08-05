package com.example.dataplatform.documentdelivery.security;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 文档交付调用系统的数据访问接口。
 */
@Mapper
public interface DocumentDeliveryClientMapper {
    DocumentDeliveryClient findByClientId(@Param("clientId") String clientId);
}

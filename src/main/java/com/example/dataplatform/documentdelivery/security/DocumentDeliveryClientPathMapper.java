package com.example.dataplatform.documentdelivery.security;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 文档交付客户端路径权限的数据访问接口。
 */
@Mapper
public interface DocumentDeliveryClientPathMapper {
    List<String> findAllowedPathPrefixesByClientId(@Param("clientId") String clientId);
}

package com.example.dataplatform.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

@Configuration
@MapperScan({
        "com.example.dataplatform.dingtalk.mapper",
        "com.example.dataplatform.documentdelivery.mapper"
})
/**
 * MyBatis Mapper 扫描配置。
 */
public class MyBatisConfig {
}

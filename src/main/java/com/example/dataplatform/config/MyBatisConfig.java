package com.example.dataplatform.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

@Configuration
@MapperScan("com.example.dataplatform.dingtalk.mapper")
public class MyBatisConfig {
}

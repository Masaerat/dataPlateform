package com.example.dataplatform;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 数据平台后端服务启动入口。
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class DataPlatformApplication {

    /**
     * 启动 Spring Boot 应用。
     */
    public static void main(String[] args) {
        SpringApplication.run(DataPlatformApplication.class, args);
    }

}

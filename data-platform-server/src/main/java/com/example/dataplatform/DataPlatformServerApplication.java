package com.example.dataplatform;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class DataPlatformServerApplication {

	public static void main(String[] args) {
		SpringApplication.run(DataPlatformServerApplication.class, args);
	}

}

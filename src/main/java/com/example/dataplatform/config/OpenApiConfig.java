package com.example.dataplatform.config;

import io.swagger.v3.oas.models.ExternalDocumentation;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {
    @Bean
    public OpenAPI dataPlatformOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Data Platform API")
                        .description("Data Platform backend API")
                        .version("0.1.0")
                        .contact(new Contact().name("Data Platform Team"))
                        .license(new License().name("Internal")))
                .externalDocs(new ExternalDocumentation()
                        .description("Project documentation")
                        .url("/"));
    }
}

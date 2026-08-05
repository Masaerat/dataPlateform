package com.example.dataplatform.dingtalk.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:openapi-docs;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=true",
        "dingtalk.export.app-key=test-app-key",
        "dingtalk.export.app-secret=test-app-secret"
})
@AutoConfigureMockMvc
class OpenApiDocumentationTests {
    @Autowired
    private MockMvc mockMvc;

    @Test
    void apiDocsEndpointReturnsOpenApiJson() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andDo(result -> {
                    if (result.getResolvedException() != null) {
                        throw result.getResolvedException();
                    }
                })
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").exists())
                .andExpect(jsonPath("$.info.title").value("Data Platform API"))
                .andExpect(jsonPath("$.paths['/api/document-deliveries']").exists())
                .andExpect(jsonPath("$.paths['/api/document-deliveries/{deliveryId}']").exists())
                .andExpect(jsonPath("$.paths['/api/document-deliveries/{deliveryId}/download']").exists());
    }
}

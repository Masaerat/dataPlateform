package com.example.dataplatform.dingtalk.controller;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
    void apiDocsEndpointDocumentsDocumentDeliveryAuthenticationAndAcceptedWorkflow() throws Exception {
        var result = mockMvc.perform(get("/v3/api-docs"))
                .andDo(mockMvcResult -> {
                    if (mockMvcResult.getResolvedException() != null) {
                        throw mockMvcResult.getResolvedException();
                    }
                })
                .andExpect(status().isOk())
                .andReturn();
        DocumentContext api = JsonPath.parse(result.getResponse().getContentAsString());

        assertThat(api.read("$.openapi", String.class)).isNotBlank();
        assertThat(api.read("$.info.title", String.class)).isEqualTo("Data Platform API");
        assertHeaderParameters(api, "/api/document-deliveries", "post",
                "X-Client-Id", "X-Api-Key", "Idempotency-Key");
        assertHeaderParameters(api, "/api/document-deliveries/{deliveryId}", "get",
                "X-Client-Id", "X-Api-Key");
        assertHeaderParameters(api, "/api/document-deliveries/{deliveryId}/download", "get",
                "X-Client-Id", "X-Api-Key");

        Map<String, Object> responses = api.read("$.paths['/api/document-deliveries'].post.responses");
        assertThat(responses).containsKey("202");
    }

    @SuppressWarnings("unchecked")
    private void assertHeaderParameters(DocumentContext api, String path, String method, String... expectedNames) {
        List<Map<String, Object>> parameters = api.read("$.paths['" + path + "']." + method + ".parameters");
        for (String expectedName : expectedNames) {
            assertThat(parameters).anySatisfy(parameter -> {
                assertThat(parameter.get("name")).isEqualTo(expectedName);
                assertThat(parameter.get("in")).isEqualTo("header");
                assertThat(parameter.get("required")).isEqualTo(true);
            });
        }
    }
}

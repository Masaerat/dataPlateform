package com.example.dataplatform.documentdelivery.security;

import com.example.dataplatform.documentdelivery.domain.enums.DocumentDeliveryStatus;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;
import com.example.dataplatform.documentdelivery.domain.vo.DocumentDeliveryCreateResponse;
import com.example.dataplatform.documentdelivery.service.DocumentDeliveryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:document-delivery-auth;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=true",
        "dingtalk.export.app-key=test-app-key",
        "dingtalk.export.app-secret=test-app-secret"
})
@AutoConfigureMockMvc
class DocumentDeliveryAuthenticationIntegrationTests {
    private static final String CLIENT_ID = "integration-system";
    private static final String API_KEY = "integration-api-key-with-at-least-32-bytes";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @MockitoBean
    private DocumentDeliveryService deliveryService;

    @BeforeEach
    void setUpClient() throws Exception {
        jdbcTemplate.update("DELETE FROM document_delivery_client_path WHERE client_id = ?", CLIENT_ID);
        jdbcTemplate.update("DELETE FROM document_delivery_client WHERE client_id = ?", CLIENT_ID);
        LocalDateTime now = LocalDateTime.now();
        String apiKeyHash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(API_KEY.getBytes(StandardCharsets.UTF_8)));
        jdbcTemplate.update("""
                        INSERT INTO document_delivery_client (
                            client_id, client_name, api_key_hash, enabled, created_at, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?)
                        """,
                CLIENT_ID, "集成测试系统", apiKeyHash, true, now, now);
        jdbcTemplate.update("""
                        INSERT INTO document_delivery_client_path (
                            client_id, allowed_path_prefix, created_at, updated_at
                        ) VALUES (?, ?, ?, ?)
                        """,
                CLIENT_ID, "知识库A/研发部", now, now);
    }

    @Test
    void productionFilterRegistrationRejectsMissingCredentials() throws Exception {
        mockMvc.perform(createRequest())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_DELIVERY_UNAUTHORIZED"));

        verifyNoInteractions(deliveryService);
    }

    @Test
    void productionFilterRegistrationAcceptsValidCredentials() throws Exception {
        when(deliveryService.create(any(), any())).thenReturn(new DocumentDeliveryCreateResponse(
                "del_integration", DocumentDeliveryStatus.PENDING, "知识库A/研发部/项目一",
                DocumentSourceType.DINGTALK_WIKI, null, "文档交付任务已创建。"));

        mockMvc.perform(createRequest()
                        .header("X-Client-Id", CLIENT_ID)
                        .header("X-Api-Key", API_KEY))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.deliveryId").value("del_integration"));

        verify(deliveryService).create(any(), any());
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder createRequest() {
        return post("/api/document-deliveries")
                .header("Idempotency-Key", "security-integration-request")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                          "path": "知识库A/研发部/项目一",
                          "includeSubfolders": true,
                          "refreshPolicy": "REFRESH_IF_STALE"
                        }
                        """);
    }
}

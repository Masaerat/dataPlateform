package com.example.dataplatform.documentdelivery.security;

import com.example.dataplatform.documentdelivery.controller.DocumentDeliveryController;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentDeliveryStatus;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;
import com.example.dataplatform.documentdelivery.domain.vo.DocumentDeliveryCreateResponse;
import com.example.dataplatform.documentdelivery.service.DocumentDeliveryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class ClientAuthenticationFilterTests {
    private static final String API_KEY = "test-api-key-with-at-least-32-bytes-001";

    @Mock
    private DocumentDeliveryClientMapper clientMapper;
    @Mock
    private DocumentDeliveryService deliveryService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ClientAuthenticationFilter filter = new ClientAuthenticationFilter(
                clientMapper, new ClientApiKeyVerifier(), new ObjectMapper());
        mockMvc = MockMvcBuilders
                .standaloneSetup(new DocumentDeliveryController(deliveryService))
                .addFilters(filter)
                .build();
    }

    @Test
    void returnsUnauthorizedWhenCredentialsAreMissing() throws Exception {
        mockMvc.perform(createRequest())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_DELIVERY_UNAUTHORIZED"));

        verifyNoInteractions(clientMapper, deliveryService);
    }

    @Test
    void protectsDeliveryApiWhenApplicationUsesContextPath() throws Exception {
        mockMvc.perform(post("/platform/api/document-deliveries")
                        .contextPath("/platform")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "path": "知识库A/研发部/项目一",
                                  "includeSubfolders": true,
                                  "refreshPolicy": "REFRESH_IF_STALE"
                                }
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_DELIVERY_UNAUTHORIZED"));

        verifyNoInteractions(clientMapper, deliveryService);
    }

    @Test
    void protectsDeliveryApiWhenRequestUsesMatrixParameters() throws Exception {
        mockMvc.perform(post("/api/document-deliveries;probe")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "path": "知识库A/研发部/项目一",
                                  "includeSubfolders": true,
                                  "refreshPolicy": "REFRESH_IF_STALE"
                                }
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_DELIVERY_UNAUTHORIZED"));

        verifyNoInteractions(clientMapper, deliveryService);
    }

    @Test
    void returnsUnauthorizedWhenApiKeyIsWrong() throws Exception {
        when(clientMapper.findByClientId("system-a")).thenReturn(client("system-a", true));

        mockMvc.perform(createRequest()
                        .header("X-Client-Id", "system-a")
                        .header("X-Api-Key", "wrong-key"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_DELIVERY_UNAUTHORIZED"));

        verifyNoInteractions(deliveryService);
    }

    @Test
    void returnsForbiddenWhenClientIsDisabled() throws Exception {
        when(clientMapper.findByClientId("system-a")).thenReturn(client("system-a", false));

        mockMvc.perform(createRequest()
                        .header("X-Client-Id", "system-a")
                        .header("X-Api-Key", API_KEY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_DELIVERY_CLIENT_DISABLED"));

        verifyNoInteractions(deliveryService);
    }

    @Test
    void letsValidClientReachController() throws Exception {
        when(clientMapper.findByClientId("system-a")).thenReturn(client("system-a", true));
        when(deliveryService.create(any(), any())).thenReturn(new DocumentDeliveryCreateResponse(
                "del_001", DocumentDeliveryStatus.PENDING, "知识库A/研发部/项目一",
                DocumentSourceType.DINGTALK_WIKI, null, "文档交付任务已创建。"));

        mockMvc.perform(createRequest()
                        .header("X-Client-Id", "system-a")
                        .header("X-Api-Key", API_KEY))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.deliveryId").value("del_001"));

        verify(deliveryService).create(any(), any());
    }

    @Test
    void doesNotAuthenticateOtherApiPaths() throws Exception {
        mockMvc.perform(get("/api/dingtalk/markdown-exports/missing"))
                .andExpect(status().isNotFound());

        verifyNoInteractions(clientMapper, deliveryService);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder createRequest() {
        return post("/api/document-deliveries")
                .header("Idempotency-Key", "security-test-request")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                          "path": "知识库A/研发部/项目一",
                          "includeSubfolders": true,
                          "refreshPolicy": "REFRESH_IF_STALE"
                        }
                        """);
    }

    private DocumentDeliveryClient client(String clientId, boolean enabled) throws Exception {
        DocumentDeliveryClient client = new DocumentDeliveryClient();
        client.setClientId(clientId);
        client.setClientName("测试系统");
        client.setApiKeyHash(HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(API_KEY.getBytes(StandardCharsets.UTF_8))));
        client.setEnabled(enabled);
        return client;
    }
}

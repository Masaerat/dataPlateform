package com.example.dataplatform.documentdelivery.controller;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentDeliveryStatus;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;
import com.example.dataplatform.documentdelivery.domain.internal.DocumentDeliveryDownload;
import com.example.dataplatform.documentdelivery.domain.vo.DocumentDeliveryCreateResponse;
import com.example.dataplatform.documentdelivery.domain.vo.DocumentDeliveryJobResponse;
import com.example.dataplatform.documentdelivery.service.DocumentDeliveryService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DocumentDeliveryController.class)
class DocumentDeliveryControllerTests {
    @Autowired
    private MockMvc mockMvc;

    @TempDir
    Path tempDir;

    @MockitoBean
    private DocumentDeliveryService deliveryService;

    @Test
    void createsDeliveryJob() throws Exception {
        when(deliveryService.create(eq("request-001"), any()))
                .thenReturn(new DocumentDeliveryCreateResponse(
                        "del_001",
                        DocumentDeliveryStatus.PENDING,
                        "知识库/目录A",
                        DocumentSourceType.DINGTALK_WIKI,
                        null,
                        "文档交付任务已创建。"
                ));

        mockMvc.perform(post("/api/document-deliveries")
                        .header("Idempotency-Key", "request-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "path": "知识库/目录A",
                                  "includeSubfolders": true,
                                  "refreshPolicy": "REFRESH_IF_STALE"
                                }
                                """))
                .andExpect(status().isAccepted())
                .andExpect(header().string(HttpHeaders.LOCATION, "/api/document-deliveries/del_001"))
                .andExpect(jsonPath("$.deliveryId").value("del_001"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.sourceType").value("DINGTALK_WIKI"));
    }

    @Test
    void returnsServiceUnavailableWhenDeliveryExecutorIsBusy() throws Exception {
        when(deliveryService.create(eq("request-busy"), any()))
                .thenThrow(new BusinessException(
                        ErrorCode.DOCUMENT_DELIVERY_BUSY,
                        "文档交付服务繁忙，请稍后重试。"
                ));

        mockMvc.perform(post("/api/document-deliveries")
                        .header("Idempotency-Key", "request-busy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "path": "知识库/目录A",
                                  "includeSubfolders": true,
                                  "refreshPolicy": "REFRESH_IF_STALE"
                                }
                                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_DELIVERY_BUSY"));
    }

    @Test
    void returnsConflictWhenIdempotencyKeyIsReusedForDifferentRequest() throws Exception {
        when(deliveryService.create(eq("request-conflict"), any()))
                .thenThrow(new BusinessException(
                        ErrorCode.DOCUMENT_DELIVERY_IDEMPOTENCY_CONFLICT,
                        "相同 Idempotency-Key 已用于不同的文档交付请求"
                ));

        mockMvc.perform(post("/api/document-deliveries")
                        .header("Idempotency-Key", "request-conflict")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "path": "知识库/目录B"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code")
                        .value("DOCUMENT_DELIVERY_IDEMPOTENCY_CONFLICT"));
    }

    @Test
    void getsDeliveryJob() throws Exception {
        DocumentDeliveryJobResponse response = new DocumentDeliveryJobResponse();
        response.setDeliveryId("del_001");
        response.setStatus(DocumentDeliveryStatus.SUCCESS);
        response.setPath("知识库/目录A");
        response.setSourceType(DocumentSourceType.DINGTALK_WIKI);
        response.setDownloadUrl("/api/document-deliveries/del_001/download");
        response.setTotalDocs(2);
        response.setExportedDocs(2);
        response.setFailedDocs(0);
        when(deliveryService.get("del_001")).thenReturn(response);

        mockMvc.perform(get("/api/document-deliveries/del_001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveryId").value("del_001"))
                .andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.downloadUrl").value("/api/document-deliveries/del_001/download"));
    }

    @Test
    void getsFailedDeliveryJobWithStructuredError() throws Exception {
        DocumentDeliveryJobResponse response = new DocumentDeliveryJobResponse();
        response.setDeliveryId("del_failed");
        response.setStatus(DocumentDeliveryStatus.FAILED);
        response.setPath("知识库/不存在目录");
        response.setSourceType(DocumentSourceType.DINGTALK_WIKI);
        response.setErrorCode("DOCUMENT_DELIVERY_PATH_NOT_FOUND");
        response.setErrorMessage("目录不存在");
        when(deliveryService.get("del_failed")).thenReturn(response);

        mockMvc.perform(get("/api/document-deliveries/del_failed"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.errorCode").value("DOCUMENT_DELIVERY_PATH_NOT_FOUND"))
                .andExpect(jsonPath("$.errorMessage").value("目录不存在"));
    }

    @Test
    void hidesOtherClientsDeliveryFromQuery() throws Exception {
        when(deliveryService.get("del-owned"))
                .thenThrow(new BusinessException(
                        ErrorCode.DOCUMENT_DELIVERY_NOT_FOUND,
                        "Document delivery job not found: del-owned"));

        mockMvc.perform(get("/api/document-deliveries/del-owned"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_DELIVERY_NOT_FOUND"));
    }

    @Test
    void hidesOtherClientsDeliveryFromDownload() throws Exception {
        when(deliveryService.download("del-owned"))
                .thenThrow(new BusinessException(
                        ErrorCode.DOCUMENT_DELIVERY_NOT_FOUND,
                        "Document delivery job not found: del-owned"));

        mockMvc.perform(get("/api/document-deliveries/del-owned/download"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_DELIVERY_NOT_FOUND"));
    }

    @Test
    void responseTypeDoesNotExposeInternalMetadata() {
        assertThat(DocumentDeliveryJobResponse.class.getDeclaredFields())
                .extracting(java.lang.reflect.Field::getName)
                .doesNotContain("packagePath", "exportJobId");
    }

    @Test
    void returnsBusinessErrorWhenDownloadIsNotReady() throws Exception {
        when(deliveryService.download("del_001"))
                .thenThrow(new BusinessException(ErrorCode.DOCUMENT_DELIVERY_NOT_READY, "文档交付包尚未准备完成。"));

        mockMvc.perform(get("/api/document-deliveries/del_001/download"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_DELIVERY_NOT_READY"));
    }

    @Test
    void returnsGoneWhenDeliveryPackageHasExpired() throws Exception {
        when(deliveryService.download("del_expired"))
                .thenThrow(new BusinessException(ErrorCode.DOCUMENT_DELIVERY_EXPIRED, "交付包已过期"));

        mockMvc.perform(get("/api/document-deliveries/del_expired/download"))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_DELIVERY_EXPIRED"));
    }

    @Test
    void returnsParamErrorWhenRefreshPolicyIsBlank() throws Exception {
        mockMvc.perform(post("/api/document-deliveries")
                        .header("Idempotency-Key", "request-invalid-policy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "path": "知识库/目录A",
                                  "includeSubfolders": true,
                                  "refreshPolicy": ""
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("PARAM_ERROR"));
    }

    @Test
    void rejectsCreateWithoutIdempotencyKey() throws Exception {
        mockMvc.perform(post("/api/document-deliveries")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "path": "知识库/目录A"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("PARAM_ERROR"));
    }

    @Test
    void downloadsReadyPackage() throws Exception {
        Path packagePath = Files.createFile(tempDir.resolve("del_001.zip"));
        Files.write(packagePath, new byte[]{1, 2, 3});
        when(deliveryService.download("del_001"))
                .thenReturn(new DocumentDeliveryDownload(packagePath, "del_001.zip", 3L));

        mockMvc.perform(get("/api/document-deliveries/del_001/download"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/zip"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"del_001.zip\""))
                .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, 3L))
                .andExpect(content().bytes(new byte[]{1, 2, 3}));
    }
}

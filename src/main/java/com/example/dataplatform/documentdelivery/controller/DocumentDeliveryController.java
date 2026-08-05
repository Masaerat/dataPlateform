package com.example.dataplatform.documentdelivery.controller;

import com.example.dataplatform.documentdelivery.domain.dto.DocumentDeliveryCreateRequest;
import com.example.dataplatform.documentdelivery.domain.internal.DocumentDeliveryDownload;
import com.example.dataplatform.documentdelivery.domain.vo.DocumentDeliveryCreateResponse;
import com.example.dataplatform.documentdelivery.domain.vo.DocumentDeliveryJobResponse;
import com.example.dataplatform.documentdelivery.service.DocumentDeliveryService;
import jakarta.validation.Valid;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/**
 * 文档交付接口控制器。
 */
@RestController
@RequestMapping("/api/document-deliveries")
public class DocumentDeliveryController {
    private final DocumentDeliveryService deliveryService;

    /**
     * 创建 DocumentDeliveryController 实例并注入所需依赖。
     */
    public DocumentDeliveryController(DocumentDeliveryService deliveryService) {
        this.deliveryService = deliveryService;
    }

    /**
     * 创建任务并触发异步处理流程。
     */
    @PostMapping
    public ResponseEntity<DocumentDeliveryCreateResponse> create(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody DocumentDeliveryCreateRequest request) {
        DocumentDeliveryCreateResponse response = deliveryService.create(idempotencyKey, request);
        return ResponseEntity.accepted()
                .location(URI.create("/api/document-deliveries/" + response.getDeliveryId()))
                .body(response);
    }

    /**
     * 查询任务状态或调用 GET API。
     */
    @GetMapping("/{deliveryId}")
    public DocumentDeliveryJobResponse get(@PathVariable String deliveryId) {
        return deliveryService.get(deliveryId);
    }

    /**
     * 返回已生成的文档交付 ZIP 下载响应。
     */
    @GetMapping("/{deliveryId}/download")
    public ResponseEntity<Resource> download(@PathVariable String deliveryId) {
        DocumentDeliveryDownload download = deliveryService.download(deliveryId);
        Resource resource = new FileSystemResource(download.path());
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + download.filename() + "\"")
                .contentLength(download.sizeBytes())
                .body(resource);
    }
}

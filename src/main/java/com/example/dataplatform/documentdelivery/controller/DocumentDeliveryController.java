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
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/document-deliveries")
public class DocumentDeliveryController {
    private final DocumentDeliveryService deliveryService;

    public DocumentDeliveryController(DocumentDeliveryService deliveryService) {
        this.deliveryService = deliveryService;
    }

    @PostMapping
    public DocumentDeliveryCreateResponse create(@Valid @RequestBody DocumentDeliveryCreateRequest request) {
        return deliveryService.create(request);
    }

    @GetMapping("/{deliveryId}")
    public DocumentDeliveryJobResponse get(@PathVariable String deliveryId) {
        return deliveryService.get(deliveryId);
    }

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

package com.example.dataplatform.documentdelivery.domain.dto;

import com.example.dataplatform.documentdelivery.domain.enums.DocumentRefreshPolicy;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class DocumentDeliveryCreateRequest {
    @NotBlank
    private String path;

    private Boolean includeSubfolders = true;

    private DocumentRefreshPolicy refreshPolicy = DocumentRefreshPolicy.REFRESH_IF_STALE;
}

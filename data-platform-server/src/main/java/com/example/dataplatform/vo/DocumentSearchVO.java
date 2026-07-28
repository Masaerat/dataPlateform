package com.example.dataplatform.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "Document search result")
public record DocumentSearchVO(
        @Schema(description = "Matched documents")
        List<DocumentVO> items
) {
}

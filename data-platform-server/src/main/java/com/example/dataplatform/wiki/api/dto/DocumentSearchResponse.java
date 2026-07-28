package com.example.dataplatform.wiki.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "文档查询结果")
public record DocumentSearchResponse(
        @Schema(description = "命中的文档列表")
        List<DocumentResponse> items
) {
}

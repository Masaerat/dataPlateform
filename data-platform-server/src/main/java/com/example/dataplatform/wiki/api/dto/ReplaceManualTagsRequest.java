package com.example.dataplatform.wiki.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

import java.util.List;

@Schema(description = "替换人工标签请求")
public record ReplaceManualTagsRequest(
        @Schema(description = "新的人工标签列表，自动标签不会被该接口覆盖")
        List<@NotBlank String> tags
) {
}

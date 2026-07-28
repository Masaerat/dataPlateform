package com.example.dataplatform.wiki.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "标签信息")
public record TagResponse(
        @Schema(description = "标签 ID", example = "1001")
        Long tagId,

        @Schema(description = "标签名称", example = "项目管理")
        String name,

        @Schema(description = "关联文档数量", example = "12")
        long documentCount
) {
}

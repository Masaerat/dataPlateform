package com.example.dataplatform.vo;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Tag view object")
public record TagVO(
        @Schema(description = "Tag ID", example = "1001")
        Long tagId,

        @Schema(description = "Tag name", example = "项目管理")
        String name,

        @Schema(description = "Related document count", example = "12")
        long documentCount
) {
}

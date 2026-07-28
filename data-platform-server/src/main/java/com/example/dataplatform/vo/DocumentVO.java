package com.example.dataplatform.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;

@Schema(description = "Document view object")
public record DocumentVO(
        @Schema(description = "Local document ID", example = "1001")
        Long docId,

        @Schema(description = "Document title", example = "03.验收报告-v1.4.0")
        String title,

        @Schema(description = "DingTalk wiki workspace name", example = "软件部_AI应用")
        String workspaceName,

        @Schema(description = "DingTalk folder path")
        List<String> dingTalkPath,

        @Schema(description = "Document tags")
        List<String> tags,

        @Schema(description = "Markdown content URL", example = "/api/wiki/docs/1001/content")
        String contentUrl,

        @Schema(description = "Local index update time")
        OffsetDateTime updatedAt
) {
}

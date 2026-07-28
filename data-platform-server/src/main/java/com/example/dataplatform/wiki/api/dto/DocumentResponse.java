package com.example.dataplatform.wiki.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;

@Schema(description = "文档信息")
public record DocumentResponse(
        @Schema(description = "本地文档 ID", example = "1001")
        Long docId,

        @Schema(description = "文档标题", example = "03.验收报告-v1.4.0")
        String title,

        @Schema(description = "钉钉知识库名称", example = "软件部_AI应用")
        String workspaceName,

        @Schema(description = "钉钉目录路径")
        List<String> dingTalkPath,

        @Schema(description = "文档标签")
        List<String> tags,

        @Schema(description = "文档 Markdown 内容访问地址", example = "/api/wiki/docs/1001/content")
        String contentUrl,

        @Schema(description = "本地索引更新时间")
        OffsetDateTime updatedAt
) {
}

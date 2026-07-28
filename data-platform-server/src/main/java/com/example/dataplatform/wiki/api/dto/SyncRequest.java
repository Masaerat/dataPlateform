package com.example.dataplatform.wiki.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

import java.util.List;

@Schema(description = "钉钉知识库同步请求")
public record SyncRequest(
        @Schema(description = "钉钉用户 unionId，用于以该用户权限访问知识库", example = "IiSY5Biig631eySFZxh6EmLAiEiE")
        @NotBlank
        String operatorId,

        @Schema(description = "钉钉知识库名称", example = "软件部_AI应用")
        @NotBlank
        String workspaceName,

        @Schema(description = "知识库下的目录路径，空数组表示同步整个知识库")
        List<String> folderPath,

        @Schema(description = "是否递归同步子目录", example = "true", defaultValue = "true")
        Boolean includeSubfolders
) {
}

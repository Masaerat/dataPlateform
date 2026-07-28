package com.example.dataplatform.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

import java.util.List;

@Schema(description = "DingTalk wiki sync request")
public record SyncDTO(
        @Schema(description = "DingTalk user unionId", example = "IiSY5Biig631eySFZxh6EmLAiEiE")
        @NotBlank
        String operatorId,

        @Schema(description = "DingTalk wiki workspace name", example = "软件部_AI应用")
        @NotBlank
        String workspaceName,

        @Schema(description = "Folder path in the workspace. Empty means sync the whole workspace.")
        List<String> folderPath,

        @Schema(description = "Whether to include child folders", example = "true", defaultValue = "true")
        Boolean includeSubfolders
) {
}

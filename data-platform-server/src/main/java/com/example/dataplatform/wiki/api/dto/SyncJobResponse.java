package com.example.dataplatform.wiki.api.dto;

import com.example.dataplatform.wiki.domain.SyncJobStatus;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "同步任务状态")
public record SyncJobResponse(
        @Schema(description = "同步任务 ID", example = "job_20260728_001")
        String jobId,

        @Schema(description = "同步任务状态")
        SyncJobStatus status,

        @Schema(description = "本次任务发现的文档总数", example = "10")
        int totalDocs,

        @Schema(description = "成功导出的文档数", example = "9")
        int exportedDocs,

        @Schema(description = "失败文档数", example = "1")
        int failedDocs
) {
}

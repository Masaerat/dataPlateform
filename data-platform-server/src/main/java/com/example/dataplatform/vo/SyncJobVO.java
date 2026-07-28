package com.example.dataplatform.vo;

import com.example.dataplatform.enums.SyncJobStatus;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Sync job view object")
public record SyncJobVO(
        @Schema(description = "Sync job ID", example = "job_20260728_001")
        String jobId,

        @Schema(description = "Sync job status")
        SyncJobStatus status,

        @Schema(description = "Total document count", example = "10")
        int totalDocs,

        @Schema(description = "Exported document count", example = "9")
        int exportedDocs,

        @Schema(description = "Failed document count", example = "1")
        int failedDocs
) {
}

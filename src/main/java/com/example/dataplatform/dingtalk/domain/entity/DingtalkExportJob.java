package com.example.dataplatform.dingtalk.domain.entity;

import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 钉钉 Markdown 导出任务的主记录。
 */
@Data
public class DingtalkExportJob {
    private Long id;
    private String jobId;
    private String operatorId;
    private String wikiPath;
    private String workspaceName;
    private String folderPathJson;
    private Boolean includeSubfolders;
    private String outputDirectory;
    private DingtalkExportJobStatus status;
    private Integer totalDocs;
    private Integer exportedDocs;
    private Integer failedDocs;
    private Integer pendingDocs;
    private Integer runningDocs;
    private String errorCode;
    private String message;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

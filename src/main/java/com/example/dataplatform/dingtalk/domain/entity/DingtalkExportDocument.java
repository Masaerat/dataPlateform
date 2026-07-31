package com.example.dataplatform.dingtalk.domain.entity;

import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 钉钉导出任务中的单篇文档执行记录。
 */
@Data
public class DingtalkExportDocument {
    private Long id;
    private String jobId;
    private String dentryUuid;
    private String docName;
    private String sourcePathJson;
    private String localPath;
    private LocalDateTime remoteUpdatedAt;
    private String remoteVersion;
    private DingtalkExportDocumentStatus status;
    private Integer retryCount;
    private Integer maxRetryCount;
    private String dingtalkTaskId;
    private String errorCode;
    private String errorMessage;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

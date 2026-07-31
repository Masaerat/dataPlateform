package com.example.dataplatform.dingtalk.domain.entity;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 钉钉文档上一次成功导出的同步状态。
 */
@Data
public class DingtalkDocumentSyncState {
    private Long id;
    private String workspaceName;
    private String dentryUuid;
    private String docName;
    private String sourcePathJson;
    private LocalDateTime remoteUpdatedAt;
    private String remoteVersion;
    private String contentHash;
    private String localPath;
    private String lastSuccessJobId;
    private LocalDateTime lastExportedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

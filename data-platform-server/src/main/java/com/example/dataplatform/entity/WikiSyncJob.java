package com.example.dataplatform.entity;

import java.time.LocalDateTime;

public class WikiSyncJob {
    private Long id;
    private String jobId;
    private String triggerType;
    private String status;
    private String operatorId;
    private String workspaceName;
    private String folderPath;
    private Boolean includeSubfolders;
    private Integer totalDocs;
    private Integer exportedDocs;
    private Integer failedDocs;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getJobId() {
        return jobId;
    }

    public void setJobId(String jobId) {
        this.jobId = jobId;
    }

    public String getTriggerType() {
        return triggerType;
    }

    public void setTriggerType(String triggerType) {
        this.triggerType = triggerType;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getOperatorId() {
        return operatorId;
    }

    public void setOperatorId(String operatorId) {
        this.operatorId = operatorId;
    }

    public String getWorkspaceName() {
        return workspaceName;
    }

    public void setWorkspaceName(String workspaceName) {
        this.workspaceName = workspaceName;
    }

    public String getFolderPath() {
        return folderPath;
    }

    public void setFolderPath(String folderPath) {
        this.folderPath = folderPath;
    }

    public Boolean getIncludeSubfolders() {
        return includeSubfolders;
    }

    public void setIncludeSubfolders(Boolean includeSubfolders) {
        this.includeSubfolders = includeSubfolders;
    }

    public Integer getTotalDocs() {
        return totalDocs;
    }

    public void setTotalDocs(Integer totalDocs) {
        this.totalDocs = totalDocs;
    }

    public Integer getExportedDocs() {
        return exportedDocs;
    }

    public void setExportedDocs(Integer exportedDocs) {
        this.exportedDocs = exportedDocs;
    }

    public Integer getFailedDocs() {
        return failedDocs;
    }

    public void setFailedDocs(Integer failedDocs) {
        this.failedDocs = failedDocs;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(LocalDateTime startedAt) {
        this.startedAt = startedAt;
    }

    public LocalDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(LocalDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}

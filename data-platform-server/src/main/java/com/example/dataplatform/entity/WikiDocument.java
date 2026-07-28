package com.example.dataplatform.entity;

import java.time.LocalDateTime;

public class WikiDocument {
    private Long id;
    private String dingtalkNodeId;
    private String title;
    private String workspaceName;
    private String dingtalkPath;
    private String syncStatus;
    private LocalDateTime sourceUpdatedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getDingtalkNodeId() {
        return dingtalkNodeId;
    }

    public void setDingtalkNodeId(String dingtalkNodeId) {
        this.dingtalkNodeId = dingtalkNodeId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getWorkspaceName() {
        return workspaceName;
    }

    public void setWorkspaceName(String workspaceName) {
        this.workspaceName = workspaceName;
    }

    public String getDingtalkPath() {
        return dingtalkPath;
    }

    public void setDingtalkPath(String dingtalkPath) {
        this.dingtalkPath = dingtalkPath;
    }

    public String getSyncStatus() {
        return syncStatus;
    }

    public void setSyncStatus(String syncStatus) {
        this.syncStatus = syncStatus;
    }

    public LocalDateTime getSourceUpdatedAt() {
        return sourceUpdatedAt;
    }

    public void setSourceUpdatedAt(LocalDateTime sourceUpdatedAt) {
        this.sourceUpdatedAt = sourceUpdatedAt;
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

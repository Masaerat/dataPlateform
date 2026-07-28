package com.example.dataplatform.service.dingtalk.model;

public record DingtalkExportTaskResult(String status, String downloadUrl, String errorMessage) {
    public boolean isSuccess() {
        return "success".equalsIgnoreCase(status);
    }

    public boolean isFailed() {
        return "failed".equalsIgnoreCase(status);
    }
}

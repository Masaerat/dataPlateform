package com.example.dataplatform.dingtalk.domain.enums;

/**
 * 钉钉 Markdown 导出任务的整体状态。
 */
public enum DingtalkExportJobStatus {
    PENDING,
    RUNNING,
    SUCCESS,
    PARTIAL_SUCCESS,
    FAILED
}

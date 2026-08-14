package com.example.dataplatform.dingtalk.domain.enums;

/**
 * 单篇钉钉文档导出的执行状态。
 */
public enum DingtalkExportDocumentStatus {
    PENDING,
    RUNNING,
    SUCCESS,
    FAILED,
    SKIPPED,
    EXCLUDED
}

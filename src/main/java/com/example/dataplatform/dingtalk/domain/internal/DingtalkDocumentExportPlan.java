package com.example.dataplatform.dingtalk.domain.internal;

import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;

/**
 * 单个钉钉文档的增量导出计划。
 */
public record DingtalkDocumentExportPlan(CollectedDingtalkDocument document,
                                         DingtalkExportDocumentStatus status,
                                         String localPath) {
    public DingtalkDocumentExportPlan {
        if (status != DingtalkExportDocumentStatus.SKIPPED) {
            localPath = null;
        }
    }

    /**
     * 创建 DingtalkDocumentExportPlan 实例并注入所需依赖。
     */
    public DingtalkDocumentExportPlan(CollectedDingtalkDocument document,
                                      DingtalkExportDocumentStatus status) {
        this(document, status, null);
    }
}

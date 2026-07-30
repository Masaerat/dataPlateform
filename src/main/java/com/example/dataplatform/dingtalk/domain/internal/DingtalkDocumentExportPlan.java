package com.example.dataplatform.dingtalk.domain.internal;

import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;

public record DingtalkDocumentExportPlan(CollectedDingtalkDocument document,
                                         DingtalkExportDocumentStatus status,
                                         String localPath) {
    public DingtalkDocumentExportPlan(CollectedDingtalkDocument document,
                                      DingtalkExportDocumentStatus status) {
        this(document, status, null);
    }
}

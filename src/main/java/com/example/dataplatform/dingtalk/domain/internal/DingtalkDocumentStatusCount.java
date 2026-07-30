package com.example.dataplatform.dingtalk.domain.internal;

import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class DingtalkDocumentStatusCount {
    private DingtalkExportDocumentStatus status;
    private Integer count;
}

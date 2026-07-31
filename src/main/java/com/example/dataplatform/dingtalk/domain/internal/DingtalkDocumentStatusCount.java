package com.example.dataplatform.dingtalk.domain.internal;

import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 按文档导出状态聚合出的数量结果。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DingtalkDocumentStatusCount {
    private DingtalkExportDocumentStatus status;
    private Integer count;
}

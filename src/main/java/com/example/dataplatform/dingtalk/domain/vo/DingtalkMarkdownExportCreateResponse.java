package com.example.dataplatform.dingtalk.domain.vo;

import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 创建钉钉 Markdown 导出任务后的响应结果。
 */
@Data
@AllArgsConstructor
public class DingtalkMarkdownExportCreateResponse {
    private String jobId;
    private DingtalkExportJobStatus status;
}

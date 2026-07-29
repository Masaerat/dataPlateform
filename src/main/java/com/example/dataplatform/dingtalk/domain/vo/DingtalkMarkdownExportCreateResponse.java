package com.example.dataplatform.dingtalk.domain.vo;

import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class DingtalkMarkdownExportCreateResponse {
    private String jobId;
    private DingtalkExportJobStatus status;
}

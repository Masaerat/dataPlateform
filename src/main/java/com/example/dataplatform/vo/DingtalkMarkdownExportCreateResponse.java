package com.example.dataplatform.vo;

import com.example.dataplatform.enums.DingtalkExportJobStatus;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class DingtalkMarkdownExportCreateResponse {
    private String jobId;
    private DingtalkExportJobStatus status;
}

package com.example.dataplatform.dingtalk.domain.vo;

import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
public class DingtalkMarkdownExportJobResponse {
    private String jobId;
    private DingtalkExportJobStatus status;
    private String wikiPath;
    private String workspaceName;
    private List<String> folderPath;
    private String outputDirectory;
    private Integer totalDocs;
    private Integer exportedDocs;
    private Integer failedDocs;
    private Integer pendingDocs;
    private Integer runningDocs;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private String message;
}

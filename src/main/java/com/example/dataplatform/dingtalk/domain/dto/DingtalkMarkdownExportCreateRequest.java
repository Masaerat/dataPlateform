package com.example.dataplatform.dingtalk.domain.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 创建钉钉 Markdown 导出任务的请求参数。
 */
@Data
public class DingtalkMarkdownExportCreateRequest {
    @NotBlank
    private String wikiPath;

    private Boolean includeSubfolders = true;

    @NotBlank
    private String outputDirectory;
}

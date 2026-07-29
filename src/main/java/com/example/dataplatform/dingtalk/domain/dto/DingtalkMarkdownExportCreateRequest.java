package com.example.dataplatform.dingtalk.domain.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class DingtalkMarkdownExportCreateRequest {
    @NotBlank
    private String wikiPath;

    private Boolean includeSubfolders = true;

    @NotBlank
    private String outputDirectory;
}

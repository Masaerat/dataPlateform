package com.example.dataplatform.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class DingtalkMarkdownExportCreateRequest {
    @NotBlank
    private String operatorId;

    @NotBlank
    private String wikiPath;

    private Boolean includeSubfolders = true;

    @NotBlank
    private String outputDirectory;
}

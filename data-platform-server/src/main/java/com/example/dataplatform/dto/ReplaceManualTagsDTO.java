package com.example.dataplatform.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

import java.util.List;

@Schema(description = "Replace manual tags request")
public record ReplaceManualTagsDTO(
        @Schema(description = "Manual tag names")
        List<@NotBlank String> tags
) {
}

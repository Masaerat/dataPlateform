package com.example.dataplatform.dingtalk.domain.dto;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DingtalkMarkdownExportCreateRequestValidationTests {
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void validRequestWithoutOperatorIdPassesValidation() {
        DingtalkMarkdownExportCreateRequest request = new DingtalkMarkdownExportCreateRequest();
        request.setWikiPath("workspace/folder/version");
        request.setOutputDirectory("E:/exports/dingtalk");

        assertThat(validator.validate(request)).isEmpty();
        assertThat(request.getIncludeSubfolders()).isTrue();
    }

    @Test
    void missingClientSuppliedFieldsFailValidation() {
        DingtalkMarkdownExportCreateRequest request = new DingtalkMarkdownExportCreateRequest();

        assertThat(validator.validate(request))
                .extracting(violation -> violation.getPropertyPath().toString())
                .contains("wikiPath", "outputDirectory")
                .doesNotContain("operatorId");
    }
}

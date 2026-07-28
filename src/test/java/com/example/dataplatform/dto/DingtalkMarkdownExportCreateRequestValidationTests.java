package com.example.dataplatform.dto;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DingtalkMarkdownExportCreateRequestValidationTests {
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void validRequestPassesValidation() {
        DingtalkMarkdownExportCreateRequest request = new DingtalkMarkdownExportCreateRequest();
        request.setOperatorId("union-id-1");
        request.setWikiPath("软件部_AI应用/版本资料/V1.4");
        request.setOutputDirectory("E:/exports/dingtalk");

        assertThat(validator.validate(request)).isEmpty();
        assertThat(request.getIncludeSubfolders()).isTrue();
    }

    @Test
    void missingRequiredFieldsFailValidation() {
        DingtalkMarkdownExportCreateRequest request = new DingtalkMarkdownExportCreateRequest();

        assertThat(validator.validate(request))
                .extracting(violation -> violation.getPropertyPath().toString())
                .contains("operatorId", "wikiPath", "outputDirectory");
    }
}

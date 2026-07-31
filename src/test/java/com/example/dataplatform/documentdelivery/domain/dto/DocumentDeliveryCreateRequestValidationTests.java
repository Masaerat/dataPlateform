package com.example.dataplatform.documentdelivery.domain.dto;

import com.example.dataplatform.documentdelivery.domain.enums.DocumentRefreshPolicy;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentDeliveryCreateRequestValidationTests {
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void rejectsBlankPath() {
        DocumentDeliveryCreateRequest request = new DocumentDeliveryCreateRequest();
        request.setPath(" ");

        assertThat(validator.validate(request))
                .extracting(violation -> violation.getPropertyPath().toString())
                .contains("path");
    }

    @Test
    void appliesDefaults() {
        DocumentDeliveryCreateRequest request = new DocumentDeliveryCreateRequest();
        request.setPath("知识库/目录A");

        assertThat(validator.validate(request)).isEmpty();
        assertThat(request.getIncludeSubfolders()).isTrue();
        assertThat(request.getRefreshPolicy()).isEqualTo(DocumentRefreshPolicy.REFRESH_IF_STALE);
    }
}

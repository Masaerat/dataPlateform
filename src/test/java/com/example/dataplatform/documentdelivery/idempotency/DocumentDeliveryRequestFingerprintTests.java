package com.example.dataplatform.documentdelivery.idempotency;

import com.example.dataplatform.documentdelivery.domain.dto.DocumentDeliveryCreateRequest;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentRefreshPolicy;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentDeliveryRequestFingerprintTests {
    private final DocumentDeliveryRequestFingerprint fingerprint = new DocumentDeliveryRequestFingerprint();

    @Test
    void normalizesDefaultRequestValues() {
        DocumentDeliveryCreateRequest omittedDefaults = request("知识库/目录A", null, null);
        DocumentDeliveryCreateRequest explicitDefaults = request(
                "知识库/目录A", true, DocumentRefreshPolicy.REFRESH_IF_STALE);

        assertThat(fingerprint.fingerprint(omittedDefaults))
                .isEqualTo(fingerprint.fingerprint(explicitDefaults));
    }

    @Test
    void changesFingerprintWhenPathChanges() {
        assertThat(fingerprint.fingerprint(request("知识库/目录A", true, null)))
                .isNotEqualTo(fingerprint.fingerprint(request("知识库/目录B", true, null)));
    }

    @Test
    void changesFingerprintWhenRecursiveOptionChanges() {
        assertThat(fingerprint.fingerprint(request("知识库/目录A", true, null)))
                .isNotEqualTo(fingerprint.fingerprint(request("知识库/目录A", false, null)));
    }

    private DocumentDeliveryCreateRequest request(String path,
                                                   Boolean includeSubfolders,
                                                   DocumentRefreshPolicy refreshPolicy) {
        DocumentDeliveryCreateRequest request = new DocumentDeliveryCreateRequest();
        request.setPath(path);
        request.setIncludeSubfolders(includeSubfolders);
        request.setRefreshPolicy(refreshPolicy);
        return request;
    }
}

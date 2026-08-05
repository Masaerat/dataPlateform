package com.example.dataplatform.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:document-delivery-attachment-limit;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=true",
        "dingtalk.export.app-key=test-app-key",
        "dingtalk.export.app-secret=test-app-secret",
        "DOCUMENT_DELIVERY_MAX_ATTACHMENT_SIZE_BYTES=2048"
})
class DocumentDeliveryAttachmentLimitConfigurationTests {
    @Autowired
    private DingtalkExportProperties dingtalkExportProperties;

    @Test
    void bindsDocumentDeliveryAttachmentLimitToDingtalkDownloaderProperties() {
        assertThat(dingtalkExportProperties.getMaxAttachmentSizeBytes()).isEqualTo(2048L);
    }
}

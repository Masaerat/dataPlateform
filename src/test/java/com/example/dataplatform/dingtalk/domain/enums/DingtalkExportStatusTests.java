package com.example.dataplatform.dingtalk.domain.enums;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DingtalkExportStatusTests {
    @Test
    void jobStatusContainsExpectedValues() {
        assertThat(DingtalkExportJobStatus.valueOf("PENDING")).isEqualTo(DingtalkExportJobStatus.PENDING);
        assertThat(DingtalkExportJobStatus.valueOf("RUNNING")).isEqualTo(DingtalkExportJobStatus.RUNNING);
        assertThat(DingtalkExportJobStatus.valueOf("SUCCESS")).isEqualTo(DingtalkExportJobStatus.SUCCESS);
        assertThat(DingtalkExportJobStatus.valueOf("PARTIAL_SUCCESS")).isEqualTo(DingtalkExportJobStatus.PARTIAL_SUCCESS);
        assertThat(DingtalkExportJobStatus.valueOf("FAILED")).isEqualTo(DingtalkExportJobStatus.FAILED);
    }

    @Test
    void documentStatusContainsExpectedValues() {
        assertThat(DingtalkExportDocumentStatus.valueOf("PENDING")).isEqualTo(DingtalkExportDocumentStatus.PENDING);
        assertThat(DingtalkExportDocumentStatus.valueOf("RUNNING")).isEqualTo(DingtalkExportDocumentStatus.RUNNING);
        assertThat(DingtalkExportDocumentStatus.valueOf("SUCCESS")).isEqualTo(DingtalkExportDocumentStatus.SUCCESS);
        assertThat(DingtalkExportDocumentStatus.valueOf("FAILED")).isEqualTo(DingtalkExportDocumentStatus.FAILED);
        assertThat(DingtalkExportDocumentStatus.valueOf("SKIPPED")).isEqualTo(DingtalkExportDocumentStatus.SKIPPED);
        assertThat(DingtalkExportDocumentStatus.valueOf("EXCLUDED")).isEqualTo(DingtalkExportDocumentStatus.EXCLUDED);
    }
}

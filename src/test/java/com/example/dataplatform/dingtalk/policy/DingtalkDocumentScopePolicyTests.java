package com.example.dataplatform.dingtalk.policy;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DingtalkDocumentScopePolicyTests {
    private final DingtalkDocumentScopePolicy policy = new DingtalkDocumentScopePolicy();

    @Test
    void excludesOnlyKnownUnsupportedTopLevelExtensionsCaseInsensitively() {
        assertThat(policy.excludedExtension("Rules.ABLE")).contains(".able");
        assertThat(policy.excludedExtension("Map.amind")).contains(".amind");
        assertThat(policy.excludedExtension("Reference.dlink")).contains(".dlink");
    }

    @Test
    void keepsSupportedAndExtensionlessDocumentsInScope() {
        assertThat(policy.excludedExtension("Workbook.xlsx")).isEmpty();
        assertThat(policy.excludedExtension("Guide.adoc")).isEmpty();
        assertThat(policy.excludedExtension("README")).isEmpty();
        assertThat(policy.excludedExtension(null)).isEmpty();
    }
}

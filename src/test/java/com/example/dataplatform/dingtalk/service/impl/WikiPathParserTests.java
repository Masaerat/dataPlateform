package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.dingtalk.domain.internal.ParsedWikiPath;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WikiPathParserTests {
    private final WikiPathParser parser = new WikiPathParser();

    @Test
    void parsesWorkspaceAndFolderPath() {
        ParsedWikiPath parsed = parser.parse("Software_AI/AI Apps/Version Docs/V1.4");

        assertThat(parsed.workspaceName()).isEqualTo("Software_AI");
        assertThat(parsed.folderPath()).containsExactly("AI Apps", "Version Docs", "V1.4");
    }

    @Test
    void oneSegmentPathMeansWorkspaceRoot() {
        ParsedWikiPath parsed = parser.parse("Software_AI");

        assertThat(parsed.workspaceName()).isEqualTo("Software_AI");
        assertThat(parsed.folderPath()).isEmpty();
    }

    @Test
    void rejectsBlankAndTraversalSegments() {
        assertThatThrownBy(() -> parser.parse(" "))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PARAM_ERROR);

        assertThatThrownBy(() -> parser.parse("Software_AI/../Docs"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PARAM_ERROR);
    }
}

package com.example.dataplatform.service.export;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.service.export.impl.DefaultWikiPathParser;
import com.example.dataplatform.service.export.model.ParsedWikiPath;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WikiPathParserTests {
    private final WikiPathParser parser = new DefaultWikiPathParser();

    @Test
    void parsesWorkspaceAndFolderPath() {
        ParsedWikiPath parsed = parser.parse("软件部_AI应用/AI应用/版本资料/V1.4");

        assertThat(parsed.workspaceName()).isEqualTo("软件部_AI应用");
        assertThat(parsed.folderPath()).containsExactly("AI应用", "版本资料", "V1.4");
    }

    @Test
    void oneSegmentPathMeansWorkspaceRoot() {
        ParsedWikiPath parsed = parser.parse("软件部_AI应用");

        assertThat(parsed.workspaceName()).isEqualTo("软件部_AI应用");
        assertThat(parsed.folderPath()).isEmpty();
    }

    @Test
    void rejectsBlankAndTraversalSegments() {
        assertThatThrownBy(() -> parser.parse(" "))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PARAM_ERROR);

        assertThatThrownBy(() -> parser.parse("软件部_AI应用/../资料"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PARAM_ERROR);
    }
}

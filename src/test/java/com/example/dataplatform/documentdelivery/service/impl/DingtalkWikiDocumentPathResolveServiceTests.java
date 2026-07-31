package com.example.dataplatform.documentdelivery.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.dingtalk.domain.internal.ParsedWikiPath;
import com.example.dataplatform.dingtalk.domain.internal.ResolvedWikiFolder;
import com.example.dataplatform.dingtalk.service.impl.DingtalkWikiPathResolver;
import com.example.dataplatform.dingtalk.service.impl.WikiPathParser;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;
import com.example.dataplatform.documentdelivery.domain.internal.ResolvedDocumentSource;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DingtalkWikiDocumentPathResolveServiceTests {
    private final WikiPathParser pathParser = mock(WikiPathParser.class);
    private final DingtalkWikiPathResolver pathResolver = mock(DingtalkWikiPathResolver.class);
    private final DingtalkExportProperties properties = new DingtalkExportProperties();
    private final DingtalkWikiDocumentPathResolveService service =
            new DingtalkWikiDocumentPathResolveService(pathParser, pathResolver, properties);

    @Test
    void resolvesDingtalkWikiPath() {
        properties.setOperatorId("operator-1");
        ParsedWikiPath parsed = new ParsedWikiPath("知识库", List.of("目录A"));
        when(pathParser.parse("知识库/目录A")).thenReturn(parsed);
        when(pathResolver.resolve("operator-1", parsed))
                .thenReturn(new ResolvedWikiFolder("知识库", List.of("目录A"), "node-1"));

        ResolvedDocumentSource source = service.resolve("知识库/目录A");

        assertThat(source.sourceType()).isEqualTo(DocumentSourceType.DINGTALK_WIKI);
        assertThat(source.sourcePath()).isEqualTo("知识库/目录A");
        assertThat(source.workspaceName()).isEqualTo("知识库");
        assertThat(source.folderPath()).containsExactly("目录A");
    }

    @Test
    void rejectsMissingOperatorId() {
        properties.setOperatorId(" ");

        assertThatThrownBy(() -> service.resolve("知识库/目录A"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("dingtalk.export.operator-id");
    }
}

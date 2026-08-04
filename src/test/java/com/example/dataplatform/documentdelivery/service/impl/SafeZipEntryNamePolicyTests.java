package com.example.dataplatform.documentdelivery.service.impl;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SafeZipEntryNamePolicyTests {
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SafeZipEntryNamePolicy policy = new SafeZipEntryNamePolicy(objectMapper);

    @ParameterizedTest
    @ValueSource(strings = {"..", ".", "/absolute", "C:\\absolute", "a/../../b"})
    void neverProducesTraversalEntry(String segment) throws JsonProcessingException {
        DingtalkExportDocument document = documentWithPath(segment, "README.md");

        String entry = policy.entryName(document, Path.of("README.md"));

        assertThat(entry).doesNotStartWith("/");
        assertThat(entry).doesNotContain("../", "..\\");
        assertThat(Path.of(entry).isAbsolute()).isFalse();
    }

    private DingtalkExportDocument documentWithPath(String segment, String docName)
            throws JsonProcessingException {
        DingtalkExportDocument document = new DingtalkExportDocument();
        document.setDentryUuid("11111111-1111-1111-1111-111111111111");
        document.setDocName(docName);
        document.setSourcePathJson(objectMapper.writeValueAsString(List.of(segment)));
        return document;
    }
}

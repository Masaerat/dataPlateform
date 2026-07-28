package com.example.dataplatform.wiki.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TagGeneratorTest {
    private final TagGenerator tagGenerator = new TagGenerator();

    @Test
    void generateCreatesTagsFromWorkspaceAndPath() {
        List<String> tags = tagGenerator.generate("软件部_AI应用", List.of("AI应用", "06_项目管理", "V1.4"));

        assertThat(tags).containsExactly("软件部_AI应用", "AI应用", "项目管理", "V1.4");
    }

    @Test
    void generateIgnoresBlankSegmentsAndRemovesDuplicates() {
        List<String> tags = tagGenerator.generate(" AI应用 ", List.of("", "01-AI应用", " 版本资料 "));

        assertThat(tags).containsExactly("AI应用", "版本资料");
    }
}

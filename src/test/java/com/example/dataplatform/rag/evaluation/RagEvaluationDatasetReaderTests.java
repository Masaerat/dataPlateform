package com.example.dataplatform.rag.evaluation;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.domain.internal.RagEvaluationCase;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagEvaluationDatasetReaderTests {
    @TempDir
    Path temporaryDirectory;

    private final RagEvaluationDatasetReader reader =
            new RagEvaluationDatasetReader(new ObjectMapper());

    @Test
    void readsVersionedChineseJsonLinesFixture() throws URISyntaxException {
        Path dataset = Path.of(getClass().getResource(
                "/rag/evaluation/retrieval-cases.jsonl").toURI());

        List<RagEvaluationCase> cases = reader.read(dataset);

        assertThat(cases).extracting(RagEvaluationCase::caseId)
                .containsExactly("database-001", "leave-001", "release-001");
        assertThat(cases.getFirst().queryText()).contains("数据库");
        assertThat(cases.get(1).workspaceKeys()).containsExactly("software", "hr");
        assertThat(cases.get(1).expectedTargets().getFirst().chunkId())
                .isEqualTo("chunk-leave");
    }

    @Test
    void acceptsBlankLinesAndUtf8Bom() throws Exception {
        Path dataset = temporaryDirectory.resolve("bom.jsonl");
        Files.writeString(dataset, "\uFEFF\n" + validCase("case-a") + "\n\n",
                StandardCharsets.UTF_8);

        assertThat(reader.read(dataset)).extracting(RagEvaluationCase::caseId)
                .containsExactly("case-a");
    }

    @Test
    void rejectsDuplicateCaseIdsWithLineNumber() throws Exception {
        Path dataset = temporaryDirectory.resolve("duplicates.jsonl");
        Files.writeString(dataset,
                validCase("duplicate") + "\n" + validCase("duplicate"));

        assertDatasetFailure(dataset)
                .hasMessageContaining("line 2")
                .hasMessageContaining("Duplicate caseId");
    }

    @Test
    void rejectsMalformedOrSemanticallyInvalidCases() throws Exception {
        Path malformed = temporaryDirectory.resolve("malformed.jsonl");
        Files.writeString(malformed, validCase("healthy") + "\n{not-json");
        assertDatasetFailure(malformed)
                .hasMessageContaining("line 2");

        Path invalid = temporaryDirectory.resolve("invalid.jsonl");
        Files.writeString(invalid,
                "{\"caseId\":\"invalid\",\"queryText\":\"query\","
                        + "\"workspaceKeys\":[\"workspace\"],\"expectedTargets\":[{"
                        + "\"workspaceKey\":\"other\",\"dentryUuid\":\"doc\"}]}");
        assertDatasetFailure(invalid)
                .hasMessageContaining("line 1")
                .hasMessageContaining("target workspace");
    }

    @Test
    void rejectsMissingEmptyAndInvalidUtf8Datasets() throws Exception {
        assertDatasetFailure(temporaryDirectory.resolve("missing.jsonl"))
                .hasMessageContaining("physical regular file");

        Path empty = Files.createFile(temporaryDirectory.resolve("empty.jsonl"));
        assertDatasetFailure(empty).hasMessageContaining("between 1 and");

        Path invalidUtf8 = temporaryDirectory.resolve("invalid-utf8.jsonl");
        Files.write(invalidUtf8, new byte[]{(byte) 0xC3, (byte) 0x28});
        assertDatasetFailure(invalidUtf8).hasMessageContaining("valid UTF-8");
    }

    private org.assertj.core.api.AbstractThrowableAssert<?, ? extends Throwable>
    assertDatasetFailure(Path path) {
        return assertThatThrownBy(() -> reader.read(path))
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(ErrorCode.RAG_EVALUATION_DATASET_INVALID));
    }

    private String validCase(String caseId) {
        return "{\"caseId\":\"" + caseId + "\",\"queryText\":\"数据库恢复\","
                + "\"workspaceKeys\":[\"software\"],\"expectedTargets\":[{"
                + "\"workspaceKey\":\"software\",\"dentryUuid\":\"doc-database\"}]}";
    }
}

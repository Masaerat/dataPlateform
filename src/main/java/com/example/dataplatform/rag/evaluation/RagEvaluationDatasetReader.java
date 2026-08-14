package com.example.dataplatform.rag.evaluation;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.rag.domain.internal.RagEvaluationCase;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class RagEvaluationDatasetReader {
    public static final long MAX_DATASET_BYTES = 5L * 1024L * 1024L;
    public static final int MAX_CASES = 1_000;

    private final ObjectMapper objectMapper;

    public RagEvaluationDatasetReader(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(
                objectMapper, "objectMapper must not be null");
    }

    public List<RagEvaluationCase> read(Path datasetPath) {
        Path normalized = validatePath(datasetPath);
        try {
            long size = Files.size(normalized);
            if (size <= 0L || size > MAX_DATASET_BYTES) {
                throw invalidDataset("Evaluation dataset must contain between 1 and "
                        + MAX_DATASET_BYTES + " bytes");
            }
            String content = decodeUtf8(Files.readAllBytes(normalized));
            return parseLines(content);
        } catch (BusinessException exception) {
            throw exception;
        } catch (IOException exception) {
            throw invalidDataset("Failed to read evaluation dataset: "
                    + safeMessage(exception));
        }
    }

    private Path validatePath(Path datasetPath) {
        if (datasetPath == null) {
            throw invalidDataset("Evaluation dataset path must not be null");
        }
        Path normalized = datasetPath.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(normalized)
                || !Files.isRegularFile(normalized, LinkOption.NOFOLLOW_LINKS)
                || !Files.isReadable(normalized)) {
            throw invalidDataset(
                    "Evaluation dataset must be a readable physical regular file");
        }
        return normalized;
    }

    private List<RagEvaluationCase> parseLines(String content) {
        String[] lines = content.split("\\R", -1);
        List<RagEvaluationCase> cases = new ArrayList<>();
        Set<String> caseIds = new HashSet<>();
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            if (index == 0 && !line.isEmpty() && line.charAt(0) == '\uFEFF') {
                line = line.substring(1);
            }
            if (line.isBlank()) {
                continue;
            }
            int lineNumber = index + 1;
            RagEvaluationCase evaluationCase = parseCase(line, lineNumber);
            if (!caseIds.add(evaluationCase.caseId())) {
                throw invalidDataset("Duplicate caseId at line " + lineNumber
                        + ": " + evaluationCase.caseId());
            }
            cases.add(evaluationCase);
            if (cases.size() > MAX_CASES) {
                throw invalidDataset("Evaluation dataset exceeds " + MAX_CASES + " cases");
            }
        }
        if (cases.isEmpty()) {
            throw invalidDataset("Evaluation dataset does not contain any cases");
        }
        return List.copyOf(cases);
    }

    private RagEvaluationCase parseCase(String line, int lineNumber) {
        try {
            return objectMapper.readValue(line, RagEvaluationCase.class);
        } catch (JsonProcessingException exception) {
            throw invalidDataset("Invalid evaluation case at line " + lineNumber
                    + ": " + exception.getOriginalMessage());
        } catch (RuntimeException exception) {
            throw invalidDataset("Invalid evaluation case at line " + lineNumber
                    + ": " + safeMessage(exception));
        }
    }

    private String decodeUtf8(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException exception) {
            throw invalidDataset("Evaluation dataset must be valid UTF-8");
        }
    }

    private String safeMessage(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.isBlank()
                ? throwable.getClass().getSimpleName() : message;
    }

    private BusinessException invalidDataset(String message) {
        return new BusinessException(ErrorCode.RAG_EVALUATION_DATASET_INVALID, message);
    }
}

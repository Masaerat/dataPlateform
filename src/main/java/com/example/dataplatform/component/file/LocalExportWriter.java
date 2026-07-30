package com.example.dataplatform.component.file;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.dingtalk.domain.internal.MarkdownConversionResult;
import com.example.dataplatform.common.util.SafePathUtil;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class LocalExportWriter {
    
    public Path resolveDocumentDirectory(Path jobOutputRoot, List<String> sourcePath) {
        Path current = jobOutputRoot;
        for (String segment : sourcePath) {
            current = current.resolve(SafePathUtil.sanitizeName(segment));
        }
        return current.normalize();
    }

    public void prepareDocumentDirectory(Path documentDirectory) {
        try {
            Files.createDirectories(documentDirectory);
            deleteIfExists(documentDirectory.resolve("README.md"));
            deleteIfExists(documentDirectory.resolve("manifest.json"));
            deleteIfExists(documentDirectory.resolve("assets"));
            deleteIfExists(documentDirectory.resolve("attachments"));
            deleteIfExists(documentDirectory.resolve("references"));
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_WRITE_FAILED,
                    "Failed to prepare local export directory: " + exception.getMessage());
        }
    }
    
    public void writeDocument(Path documentDirectory, String docName, String dentryUuid, MarkdownConversionResult result) {
        try {
            Files.createDirectories(documentDirectory);
            if (result.imagesExtracted() > 0) {
                Files.createDirectories(documentDirectory.resolve("assets"));
            }
            Files.writeString(documentDirectory.resolve("README.md"), result.markdown());
            String manifest = """
                    {
                      "docName": "%s",
                      "dentryUuid": "%s",
                      "sourceExportFormat": "docx",
                      "outputFormat": "markdown-assets",
                      "status": "SUCCESS",
                      "imagesExtracted": %d,
                      "warnings": %s
                    }
                    """.formatted(escapeJson(docName), escapeJson(dentryUuid), result.imagesExtracted(), toJsonArray(result.warnings()));
            Files.writeString(documentDirectory.resolve("manifest.json"), manifest);
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_WRITE_FAILED, "Failed to write local export files: " + exception.getMessage());
        }
    }

    private void deleteIfExists(Path path) throws Exception {
        if (!Files.exists(path)) {
            return;
        }
        if (Files.isDirectory(path)) {
            try (var stream = Files.walk(path)) {
                List<Path> paths = stream.sorted(Comparator.reverseOrder()).toList();
                for (Path item : paths) {
                    Files.deleteIfExists(item);
                }
            }
            return;
        }
        Files.deleteIfExists(path);
    }

    private String escapeJson(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private String toJsonArray(List<String> values) {
        return "[" + values.stream()
                .map(value -> "\"" + escapeJson(value) + "\"")
                .collect(Collectors.joining(",")) + "]";
    }
}

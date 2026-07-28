package com.example.dataplatform.service.export;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.service.export.model.MarkdownConversionResult;
import com.example.dataplatform.util.SafePathUtil;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

@Component
public class LocalExportWriter {
    public Path resolveDocumentDirectory(Path jobOutputRoot, List<String> sourcePath) {
        Path current = jobOutputRoot;
        for (String segment : sourcePath) {
            current = current.resolve(SafePathUtil.sanitizeName(segment));
        }
        return current.normalize();
    }

    public void writeDocument(Path documentDirectory, String docName, String dentryUuid, MarkdownConversionResult result) {
        try {
            Files.createDirectories(documentDirectory.resolve("assets"));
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
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_WRITE_FAILED, "写入本地导出文件失败：" + exception.getMessage());
        }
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

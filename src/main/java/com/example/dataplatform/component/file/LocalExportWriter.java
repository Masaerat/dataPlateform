package com.example.dataplatform.component.file;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.dingtalk.domain.internal.MarkdownConversionResult;
import com.example.dataplatform.common.util.SafePathUtil;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 负责创建本地导出目录并写入 Markdown 与清单文件。
 */
@Service
public class LocalExportWriter {
    
    /**
     * 计算单篇文档的本地输出目录。
     */
    public Path resolveDocumentDirectory(Path jobOutputRoot, List<String> sourcePath) {
        Path current = jobOutputRoot;
        for (String segment : sourcePath) {
            current = current.resolve(SafePathUtil.sanitizeName(segment));
        }
        return current.normalize();
    }

    /**
     * 计算任务隔离的单篇文档临时输出目录。
     */
    public Path resolveStagingDirectory(Path outputRoot, String jobId, String dentryUuid) {
        Path normalizedRoot = outputRoot.toAbsolutePath().normalize();
        Path stagingDirectory = normalizedRoot.resolve(".staging")
                .resolve(SafePathUtil.sanitizeName(jobId))
                .resolve(SafePathUtil.sanitizeName(dentryUuid))
                .normalize();
        if (!stagingDirectory.startsWith(normalizedRoot)) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID, "Staging directory is outside output root");
        }
        return stagingDirectory;
    }

    /**
     * 创建并清理受管 staging 目录，写入前拒绝任意中间层符号链接。
     */
    public Path prepareStagingDirectory(Path outputRoot, String jobId, String dentryUuid) {
        Path normalizedRoot = outputRoot.toAbsolutePath().normalize();
        Path stagingDirectory = resolveStagingDirectory(normalizedRoot, jobId, dentryUuid);
        try {
            Files.createDirectories(normalizedRoot);
            Path current = normalizedRoot;
            for (Path segment : normalizedRoot.relativize(stagingDirectory)) {
                current = current.resolve(segment);
                createDirectoryWithoutFollowingLinks(current);
            }
            prepareDocumentDirectory(stagingDirectory);
            return stagingDirectory;
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID,
                    "Failed to prepare managed staging directory: " + exception.getMessage());
        }
    }

    /**
     * 准备单篇文档的本地输出目录。
     */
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

    /**
     * 删除失败任务留下的临时文档目录。
     */
    public void deleteDocumentDirectory(Path documentDirectory) {
        try {
            deleteIfExists(documentDirectory);
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_WRITE_FAILED,
                    "Failed to delete local export directory: " + exception.getMessage());
        }
    }
    
    /**
     * 写入文档 Markdown 文件和 manifest 清单。
     */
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

    /**
     * 删除已存在的文件或目录，为重新写入导出结果做准备。
     */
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

    private void createDirectoryWithoutFollowingLinks(Path directory) throws Exception {
        if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
            try {
                Files.createDirectory(directory);
            } catch (java.nio.file.FileAlreadyExistsException ignored) {
                // 由下面的无跟随校验处理并发创建或链接替换。
            }
        }
        if (Files.isSymbolicLink(directory)
                || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID,
                    "Managed staging path contains a symbolic link or non-directory entry");
        }
    }

    /**
     * 转义写入清单文件时需要保护的 JSON 字符。
     */
    private String escapeJson(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /**
     * 将路径片段列表序列化为 JSON 数组字符串。
     */
    private String toJsonArray(List<String> values) {
        return "[" + values.stream()
                .map(value -> "\"" + escapeJson(value) + "\"")
                .collect(Collectors.joining(",")) + "]";
    }
}

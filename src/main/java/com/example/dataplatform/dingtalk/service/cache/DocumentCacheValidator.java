package com.example.dataplatform.dingtalk.service.cache;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * 校验临时目录和已发布缓存的路径边界与内容完整性。
 */
@Component
public class DocumentCacheValidator {
    private static final LinkOption[] NO_FOLLOW_LINKS = {LinkOption.NOFOLLOW_LINKS};

    private final ObjectMapper objectMapper;

    public DocumentCacheValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void validate(Path documentDirectory, Path trustedRoot, String dentryUuid, String directoryType) {
        Path normalizedDirectory = documentDirectory.toAbsolutePath().normalize();
        Path normalizedRoot = trustedRoot.toAbsolutePath().normalize();
        if (!normalizedDirectory.startsWith(normalizedRoot)) {
            throw invalid(directoryType + " directory is outside trusted root");
        }
        validateDirectoryChain(normalizedRoot, normalizedDirectory, directoryType);

        Path readme = normalizedDirectory.resolve("README.md");
        Path manifest = normalizedDirectory.resolve("manifest.json");
        if (!Files.isRegularFile(readme, NO_FOLLOW_LINKS)
                || !Files.isRegularFile(manifest, NO_FOLLOW_LINKS)) {
            throw invalid(directoryType + " directory is incomplete");
        }
        try {
            JsonNode manifestJson = objectMapper.readTree(manifest.toFile());
            if (!dentryUuid.equals(manifestJson.path("dentryUuid").asText())) {
                throw invalid(directoryType + " manifest dentryUuid does not match");
            }
        } catch (IOException exception) {
            throw invalid("Failed to read " + directoryType + " manifest: " + exception.getMessage());
        }
    }

    public boolean isValid(Path documentDirectory, Path trustedRoot, String dentryUuid) {
        try {
            validate(documentDirectory, trustedRoot, dentryUuid, "Published cache");
            return true;
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private void validateDirectoryChain(Path root, Path directory, String directoryType) {
        Path current = root;
        validatePhysicalDirectory(current, directoryType);
        for (Path segment : root.relativize(directory)) {
            current = current.resolve(segment);
            validatePhysicalDirectory(current, directoryType);
        }
        try {
            if (!directory.toRealPath().startsWith(root.toRealPath())) {
                throw invalid(directoryType + " directory escapes trusted root");
            }
        } catch (IOException exception) {
            throw invalid("Failed to resolve " + directoryType + " directory: " + exception.getMessage());
        }
    }

    private void validatePhysicalDirectory(Path directory, String directoryType) {
        if (Files.isSymbolicLink(directory) || !Files.isDirectory(directory, NO_FOLLOW_LINKS)) {
            throw invalid(directoryType + " path contains a symbolic link or non-directory entry");
        }
    }

    private BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID, message);
    }
}

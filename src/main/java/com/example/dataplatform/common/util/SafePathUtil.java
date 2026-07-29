package com.example.dataplatform.common.util;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;

import java.nio.file.Path;

public final class SafePathUtil {
    private SafePathUtil() {
    }

    public static String sanitizeName(String name) {
        if (name == null || name.isBlank()) {
            return "untitled";
        }
        String sanitized = name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        return sanitized.isEmpty() ? "untitled" : sanitized;
    }

    public static Path resolveOutputRoot(String requestedOutputDirectory, String jobId) {
        if (requestedOutputDirectory == null || requestedOutputDirectory.isBlank()) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID, "outputDirectory must not be blank");
        }
        Path requested = Path.of(requestedOutputDirectory).normalize();
        if (!requested.isAbsolute() || requested.toString().contains("..")) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID, "outputDirectory must be an absolute local path");
        }
        return requested.resolve(sanitizeName(jobId)).normalize();
    }
}

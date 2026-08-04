package com.example.dataplatform.common.util;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;

import java.nio.file.Path;

/**
 * 本地文件名和输出路径的安全处理工具。
 */
public final class SafePathUtil {
    /**
     * 创建 SafePathUtil 实例并注入所需依赖。
     */
    private SafePathUtil() {
    }

    /**
     * 将外部名称转换为可用于本地路径的安全文件名。
     */
    public static String sanitizeName(String name) {
        if (name == null || name.isBlank()) {
            return "untitled";
        }
        String trimmed = name.trim();
        if (".".equals(trimmed) || "..".equals(trimmed)) {
            return "untitled";
        }
        String sanitized = trimmed.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        return sanitized.isEmpty() ? "untitled" : sanitized;
    }

    /**
     * 校验并解析本地输出根目录。
     */
    public static Path resolveOutputRoot(String requestedOutputDirectory, String jobId) {
        if (requestedOutputDirectory == null || requestedOutputDirectory.isBlank()) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID, "outputDirectory must not be blank");
        }
        Path requested = Path.of(requestedOutputDirectory).normalize();
        if (!requested.isAbsolute() || requested.toString().contains("..")) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID, "outputDirectory must be an absolute local path");
        }
        return requested;
    }
}

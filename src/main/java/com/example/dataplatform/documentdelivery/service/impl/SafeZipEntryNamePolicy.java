package com.example.dataplatform.documentdelivery.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.common.util.SafePathUtil;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 根据钉钉来源路径生成安全、可移植的 ZIP 条目名称。
 */
public class SafeZipEntryNamePolicy {
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    public SafeZipEntryNamePolicy(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 生成文档文件的标准 ZIP 条目名称。
     */
    public String entryName(DingtalkExportDocument document, Path relativeFile) {
        return buildEntryName(document, relativeFile, false);
    }

    /**
     * 在文档目录后追加 UUID 短后缀，用于解决清洗后的名称冲突。
     */
    String entryNameWithUuidSuffix(DingtalkExportDocument document, Path relativeFile) {
        return buildEntryName(document, relativeFile, true);
    }

    private String buildEntryName(DingtalkExportDocument document, Path relativeFile, boolean appendUuid) {
        List<String> sourceSegments = sourceSegments(document);
        if (appendUuid) {
            int lastIndex = sourceSegments.size() - 1;
            sourceSegments.set(lastIndex, sourceSegments.get(lastIndex) + "-" + uuidPrefix(document));
        }

        List<String> entrySegments = new ArrayList<>(sourceSegments);
        if (relativeFile != null) {
            for (Path segment : relativeFile) {
                entrySegments.add(sanitizeSegment(segment.toString()));
            }
        }
        String entry = String.join("/", entrySegments);
        if (entry.startsWith("/") || entry.contains("../") || entry.contains("..\\")) {
            throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_UNSAFE_PATH, "ZIP 条目路径不安全");
        }
        return entry;
    }

    private List<String> sourceSegments(DingtalkExportDocument document) {
        List<String> rawSegments = parseSourcePath(document.getSourcePathJson());
        if (rawSegments.isEmpty()) {
            rawSegments = List.of(document.getDocName());
        }

        List<String> sanitized = new ArrayList<>();
        for (String rawSegment : rawSegments) {
            addSanitizedParts(sanitized, rawSegment);
        }
        if (sanitized.isEmpty()) {
            sanitized.add("untitled");
        }
        return sanitized;
    }

    private void addSanitizedParts(List<String> target, String rawSegment) {
        if (rawSegment == null || rawSegment.isBlank()) {
            target.add("untitled");
            return;
        }
        String withoutDrive = rawSegment.replaceFirst("^[A-Za-z]:", "");
        String withoutLeadingSeparators = withoutDrive.replaceFirst("^[\\\\/]+", "");
        if (withoutLeadingSeparators.isEmpty()) {
            target.add("untitled");
            return;
        }
        for (String part : withoutLeadingSeparators.split("[\\\\/]", -1)) {
            target.add(sanitizeSegment(part));
        }
    }

    private String sanitizeSegment(String segment) {
        return SafePathUtil.sanitizeName(segment);
    }

    private String uuidPrefix(DingtalkExportDocument document) {
        String uuid = SafePathUtil.sanitizeName(document.getDentryUuid());
        return uuid.substring(0, Math.min(8, uuid.length()));
    }

    private List<String> parseSourcePath(String sourcePathJson) {
        if (sourcePathJson == null || sourcePathJson.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(sourcePathJson, STRING_LIST);
        } catch (IOException exception) {
            return List.of();
        }
    }
}

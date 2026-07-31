package com.example.dataplatform.documentdelivery.domain.internal;

import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;

import java.util.List;

/**
 * 文档来源路径解析后的业务描述。
 */
public record ResolvedDocumentSource(
        DocumentSourceType sourceType,
        String sourcePath,
        String workspaceName,
        List<String> folderPath
) {
}

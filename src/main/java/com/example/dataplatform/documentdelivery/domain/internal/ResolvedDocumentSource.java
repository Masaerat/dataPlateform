package com.example.dataplatform.documentdelivery.domain.internal;

import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;

import java.util.List;

public record ResolvedDocumentSource(
        DocumentSourceType sourceType,
        String sourcePath,
        String workspaceName,
        List<String> folderPath
) {
}

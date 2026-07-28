package com.example.dataplatform.service.export.model;

import java.util.List;

public record ResolvedWikiFolder(String workspaceName, List<String> folderPath, String nodeId) {
}

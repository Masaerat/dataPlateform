package com.example.dataplatform.dingtalk.domain.internal;

import java.util.List;

public record ResolvedWikiFolder(String workspaceName, List<String> folderPath, String nodeId) {
}

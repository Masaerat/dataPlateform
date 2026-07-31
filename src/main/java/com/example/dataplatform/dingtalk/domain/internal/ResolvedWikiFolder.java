package com.example.dataplatform.dingtalk.domain.internal;

import java.util.List;

/**
 * 钉钉知识库路径解析后的目录节点。
 */
public record ResolvedWikiFolder(String workspaceName, List<String> folderPath, String nodeId) {
}

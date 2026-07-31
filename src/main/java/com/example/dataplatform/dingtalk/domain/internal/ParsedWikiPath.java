package com.example.dataplatform.dingtalk.domain.internal;

import java.util.List;

/**
 * 规范化后的钉钉知识库路径。
 */
public record ParsedWikiPath(String workspaceName, List<String> folderPath) {
}

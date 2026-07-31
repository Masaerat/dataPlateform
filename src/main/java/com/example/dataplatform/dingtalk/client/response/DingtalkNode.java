package com.example.dataplatform.dingtalk.client.response;

import java.time.LocalDateTime;

/**
 * 钉钉知识库节点信息。
 */
public record DingtalkNode(String nodeId, String name, String type,
                           LocalDateTime remoteUpdatedAt, String remoteVersion) {
    /**
     * 创建 DingtalkNode 实例并注入所需依赖。
     */
    public DingtalkNode(String nodeId, String name, String type) {
        this(nodeId, name, type, null, null);
    }

    /**
     * 判断节点是否为目录。
     */
    public boolean isFolder() {
        return "FOLDER".equalsIgnoreCase(type);
    }

    /**
     * 判断节点是否为文件。
     */
    public boolean isFile() {
        return "FILE".equalsIgnoreCase(type);
    }
}

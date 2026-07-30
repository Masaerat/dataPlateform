package com.example.dataplatform.dingtalk.client.response;

import java.time.LocalDateTime;

public record DingtalkNode(String nodeId, String name, String type,
                           LocalDateTime remoteUpdatedAt, String remoteVersion) {
    public DingtalkNode(String nodeId, String name, String type) {
        this(nodeId, name, type, null, null);
    }

    public boolean isFolder() {
        return "FOLDER".equalsIgnoreCase(type);
    }

    public boolean isFile() {
        return "FILE".equalsIgnoreCase(type);
    }
}

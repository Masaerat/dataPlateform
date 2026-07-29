package com.example.dataplatform.dingtalk.client.response;

public record DingtalkNode(String nodeId, String name, String type) {
    public boolean isFolder() {
        return "FOLDER".equalsIgnoreCase(type);
    }

    public boolean isFile() {
        return "FILE".equalsIgnoreCase(type);
    }
}

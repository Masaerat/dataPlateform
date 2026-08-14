package com.example.dataplatform.dingtalk.client.response;

import java.util.Map;

/**
 * 钉钉物理文件下载地址及请求签名头。
 */
public record DingtalkFileDownloadInfo(String protocol, String downloadUrl, Map<String, String> headers) {
    public DingtalkFileDownloadInfo {
        headers = headers == null ? Map.of() : Map.copyOf(headers);
    }
}

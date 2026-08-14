package com.example.dataplatform.dingtalk.client.response;

/**
 * 钉钉知识库文件 UUID 对应的存储位置。
 */
public record DingtalkDentryLocation(String dentryUuid, String dentryId, String spaceId) {
}

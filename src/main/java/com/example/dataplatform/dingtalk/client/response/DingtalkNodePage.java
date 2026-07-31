package com.example.dataplatform.dingtalk.client.response;

import java.util.List;

/**
 * 钉钉分页节点列表响应。
 */
public record DingtalkNodePage<T>(List<T> items, String nextToken) {
}

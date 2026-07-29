package com.example.dataplatform.dingtalk.client.response;

import java.util.List;

public record DingtalkNodePage<T>(List<T> items, String nextToken) {
}

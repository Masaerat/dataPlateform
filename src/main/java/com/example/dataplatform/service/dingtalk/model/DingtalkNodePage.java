package com.example.dataplatform.service.dingtalk.model;

import java.util.List;

public record DingtalkNodePage<T>(List<T> items, String nextToken) {
}

package com.example.dataplatform.dingtalk.domain.internal;

import java.util.List;

public record CollectedDingtalkDocument(String dentryUuid, String name, List<String> sourcePath) {
}

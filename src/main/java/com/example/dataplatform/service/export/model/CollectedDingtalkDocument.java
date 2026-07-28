package com.example.dataplatform.service.export.model;

import java.util.List;

public record CollectedDingtalkDocument(String dentryUuid, String name, List<String> sourcePath) {
}

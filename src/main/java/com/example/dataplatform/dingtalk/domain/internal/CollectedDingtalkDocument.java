package com.example.dataplatform.dingtalk.domain.internal;

import java.time.LocalDateTime;
import java.util.List;

public record CollectedDingtalkDocument(String dentryUuid, String name, List<String> sourcePath,
                                        LocalDateTime remoteUpdatedAt, String remoteVersion) {
    public CollectedDingtalkDocument(String dentryUuid, String name, List<String> sourcePath) {
        this(dentryUuid, name, sourcePath, null, null);
    }
}

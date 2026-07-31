package com.example.dataplatform.dingtalk.domain.internal;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 从钉钉知识库目录中采集到的待导出文档快照。
 */
public record CollectedDingtalkDocument(String dentryUuid, String name, List<String> sourcePath,
                                        LocalDateTime remoteUpdatedAt, String remoteVersion) {
    /**
     * 创建 CollectedDingtalkDocument 实例并注入所需依赖。
     */
    public CollectedDingtalkDocument(String dentryUuid, String name, List<String> sourcePath) {
        this(dentryUuid, name, sourcePath, null, null);
    }
}

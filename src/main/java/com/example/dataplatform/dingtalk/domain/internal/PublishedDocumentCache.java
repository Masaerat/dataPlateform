package com.example.dataplatform.dingtalk.domain.internal;

import java.nio.file.Path;

/**
 * 已原子发布的不可变文档缓存。
 */
public record PublishedDocumentCache(Path path, String versionKey) {
}

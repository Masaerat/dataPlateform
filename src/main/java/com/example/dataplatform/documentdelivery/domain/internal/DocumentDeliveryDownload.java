package com.example.dataplatform.documentdelivery.domain.internal;

import java.nio.file.Path;

/**
 * 文档交付下载文件信息。
 */
public record DocumentDeliveryDownload(Path path, String filename, long sizeBytes) {
}

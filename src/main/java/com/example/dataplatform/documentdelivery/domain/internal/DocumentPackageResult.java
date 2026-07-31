package com.example.dataplatform.documentdelivery.domain.internal;

import java.nio.file.Path;

/**
 * 文档交付打包后的结果信息。
 */
public record DocumentPackageResult(Path packagePath, long packageSizeBytes, int packagedDocs, int failedDocs) {
}

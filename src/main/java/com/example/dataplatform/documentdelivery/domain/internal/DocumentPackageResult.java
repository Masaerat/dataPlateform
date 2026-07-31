package com.example.dataplatform.documentdelivery.domain.internal;

import java.nio.file.Path;

public record DocumentPackageResult(Path packagePath, long packageSizeBytes, int packagedDocs, int failedDocs) {
}

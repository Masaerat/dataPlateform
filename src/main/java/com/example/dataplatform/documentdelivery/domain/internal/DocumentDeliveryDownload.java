package com.example.dataplatform.documentdelivery.domain.internal;

import java.nio.file.Path;

public record DocumentDeliveryDownload(Path path, String filename, long sizeBytes) {
}

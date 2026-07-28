package com.example.dataplatform.service.export.model;

import java.util.List;

public record MarkdownConversionResult(String markdown, int imagesExtracted, List<String> warnings) {
}

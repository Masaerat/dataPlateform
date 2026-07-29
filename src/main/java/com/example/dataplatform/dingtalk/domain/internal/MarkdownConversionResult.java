package com.example.dataplatform.dingtalk.domain.internal;

import java.util.List;

public record MarkdownConversionResult(String markdown, int imagesExtracted, List<String> warnings) {
}

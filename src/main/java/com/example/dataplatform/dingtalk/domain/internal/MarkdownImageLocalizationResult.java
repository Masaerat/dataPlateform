package com.example.dataplatform.dingtalk.domain.internal;

import java.util.List;

public record MarkdownImageLocalizationResult(String markdown, int imagesLinked, List<String> warnings) {
}

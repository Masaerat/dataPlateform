package com.example.dataplatform.dingtalk.domain.internal;

import java.util.List;

/**
 * Markdown 图片链接本地化后的结果。
 */
public record MarkdownImageLocalizationResult(String markdown, int imagesLinked, List<String> warnings) {
}

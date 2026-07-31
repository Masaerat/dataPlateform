package com.example.dataplatform.dingtalk.domain.internal;

import java.util.List;

/**
 * DOCX 转 Markdown 后的文本、图片数量和告警信息。
 */
public record MarkdownConversionResult(String markdown, int imagesExtracted, List<String> warnings) {
}

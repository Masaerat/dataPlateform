package com.example.dataplatform.component.document;

import com.example.dataplatform.dingtalk.domain.internal.MarkdownImageLocalizationResult;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 将 Markdown 图片引用替换为本地提取出的图片路径。
 */
@Component
public class MarkdownImageLocalizer {
    private static final Pattern MARKDOWN_IMAGE = Pattern.compile("!\\[([^]]*)]\\((\\S+)(?:\\s+\"[^\"]*\")?\\)");

    
    /**
     * 按顺序将 Markdown 中的图片链接替换为本地图片路径。
     */
    public MarkdownImageLocalizationResult localize(String markdown, List<String> localImagePaths) {
        Matcher matcher = MARKDOWN_IMAGE.matcher(markdown);
        StringBuilder rewritten = new StringBuilder();
        List<String> warnings = new ArrayList<>();
        int imageIndex = 0;
        while (matcher.find()) {
            String alt = matcher.group(1);
            if (imageIndex >= localImagePaths.size()) {
                warnings.add("Markdown image has no matching DOCX image: " + alt);
                continue;
            }
            String replacement = "![" + alt + "](" + localImagePaths.get(imageIndex) + ")";
            matcher.appendReplacement(rewritten, Matcher.quoteReplacement(replacement));
            imageIndex++;
        }
        matcher.appendTail(rewritten);
        if (localImagePaths.size() > imageIndex) {
            warnings.add("DOCX contains extra images: " + (localImagePaths.size() - imageIndex));
        }
        return new MarkdownImageLocalizationResult(rewritten.toString(), imageIndex, warnings);
    }
}

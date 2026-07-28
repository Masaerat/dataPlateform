package com.example.dataplatform.service.export.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.service.export.DocxToMarkdownConverter;
import com.example.dataplatform.service.export.model.MarkdownConversionResult;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Component
public class SimpleDocxToMarkdownConverter implements DocxToMarkdownConverter {
    @Override
    public MarkdownConversionResult convert(Path docxFile, Path documentOutputDirectory, String docName, String dentryUuid) {
        try {
            Files.createDirectories(documentOutputDirectory.resolve("assets"));
            List<String> warnings = new ArrayList<>();
            int imageCount = extractImages(docxFile, documentOutputDirectory.resolve("assets"));
            String markdown = "# " + docName + System.lineSeparator()
                    + System.lineSeparator()
                    + "> 本文档由 DOCX 导出转换生成。第一版转换器保留标题和图片资源，复杂正文结构将在后续增强。"
                    + System.lineSeparator();
            if (imageCount == 0) {
                warnings.add("DOCX 中未发现图片资源");
            }
            return new MarkdownConversionResult(markdown, imageCount, warnings);
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.DOCX_CONVERT_FAILED, "DOCX 转 Markdown 失败：" + exception.getMessage());
        }
    }

    private int extractImages(Path docxFile, Path assetsDirectory) throws Exception {
        int count = 0;
        try (InputStream inputStream = Files.newInputStream(docxFile);
             ZipInputStream zipInputStream = new ZipInputStream(inputStream)) {
            ZipEntry entry;
            while ((entry = zipInputStream.getNextEntry()) != null) {
                if (!entry.isDirectory() && entry.getName().startsWith("word/media/")) {
                    count++;
                    String extension = extensionOf(entry.getName());
                    Path target = assetsDirectory.resolve(String.format("image-%02d%s", count, extension));
                    Files.copy(zipInputStream, target);
                }
            }
        }
        return count;
    }

    private String extensionOf(String name) {
        int index = name.lastIndexOf('.');
        return index >= 0 ? name.substring(index) : ".bin";
    }
}

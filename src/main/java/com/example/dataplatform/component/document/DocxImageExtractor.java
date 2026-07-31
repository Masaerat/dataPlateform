package com.example.dataplatform.component.document;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 从 DOCX 文件中提取图片资源到本地目录。
 */
@Component
public class DocxImageExtractor {
    
    /**
     * 从 DOCX 文件中提取图片并返回相对路径。
     */
    public List<String> extractImages(Path docxFile, Path documentOutputDirectory) {
        try {
            Path assetsDirectory = documentOutputDirectory.resolve("assets");
            Files.createDirectories(assetsDirectory);
            List<DocxImage> images = readImages(docxFile);
            images.sort(Comparator.comparing(DocxImage::sourceName));

            List<String> relativePaths = new ArrayList<>();
            for (int index = 0; index < images.size(); index++) {
                DocxImage image = images.get(index);
                String fileName = String.format("image-%02d%s", index + 1, image.extension());
                Files.write(assetsDirectory.resolve(fileName), image.bytes());
                relativePaths.add("assets/" + fileName);
            }
            return relativePaths;
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.DOCX_CONVERT_FAILED,
                    "DOCX image extraction failed: " + exception.getMessage());
        }
    }

    /**
     * 读取 DOCX 包中的图片资源。
     */
    private List<DocxImage> readImages(Path docxFile) throws Exception {
        List<DocxImage> images = new ArrayList<>();
        try (InputStream inputStream = Files.newInputStream(docxFile);
             ZipInputStream zipInputStream = new ZipInputStream(inputStream)) {
            ZipEntry entry;
            while ((entry = zipInputStream.getNextEntry()) != null) {
                if (!entry.isDirectory() && entry.getName().startsWith("word/media/")) {
                    images.add(new DocxImage(entry.getName(), extensionOf(entry.getName()), readAllBytes(zipInputStream)));
                }
            }
        }
        return images;
    }

    /**
     * 读取输入流中的全部字节。
     */
    private byte[] readAllBytes(InputStream inputStream) throws Exception {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        inputStream.transferTo(outputStream);
        return outputStream.toByteArray();
    }

    /**
     * 从 DOCX 图片资源名称中提取文件扩展名。
     */
    private String extensionOf(String name) {
        int index = name.lastIndexOf('.');
        return index >= 0 ? name.substring(index) : ".bin";
    }

    /**
     * DOCX 压缩包中的图片资源内容。
     */
    private record DocxImage(String sourceName, String extension, byte[] bytes) {
    }
}

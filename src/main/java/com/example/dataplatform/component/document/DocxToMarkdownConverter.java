package com.example.dataplatform.component.document;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.dingtalk.domain.internal.MarkdownConversionResult;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 将 DOCX 文档内容转换为 Markdown 文本和本地资源。
 */
@Component
public class DocxToMarkdownConverter {
    
    /**
     * 将 DOCX 文件转换为 Markdown，并提取图片资源。
     */
    public MarkdownConversionResult convert(Path docxFile, Path documentOutputDirectory, String docName, String dentryUuid) {
        try {
            Path assetsDirectory = documentOutputDirectory.resolve("assets");
            Files.createDirectories(assetsDirectory);

            List<String> warnings = new ArrayList<>();
            List<String> imagePaths = extractImages(docxFile, assetsDirectory);
            String markdown = buildMarkdown(docName, readDocumentXml(docxFile), imagePaths);
            if (imagePaths.isEmpty()) {
                warnings.add("DOCX contains no image resources");
            }
            return new MarkdownConversionResult(markdown, imagePaths.size(), warnings);
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.DOCX_CONVERT_FAILED,
                    "DOCX to Markdown conversion failed: " + exception.getMessage());
        }
    }

    /**
     * 从 DOCX 文件中提取图片并返回相对路径。
     */
    private List<String> extractImages(Path docxFile, Path assetsDirectory) throws Exception {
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

        images.sort(Comparator.comparing(DocxImage::sourceName));
        List<String> relativePaths = new ArrayList<>();
        for (int index = 0; index < images.size(); index++) {
            DocxImage image = images.get(index);
            String fileName = String.format("image-%02d%s", index + 1, image.extension());
            Files.write(assetsDirectory.resolve(fileName), image.bytes());
            relativePaths.add("assets/" + fileName);
        }
        return relativePaths;
    }

    /**
     * 读取 DOCX 包中的主文档 XML。
     */
    private String readDocumentXml(Path docxFile) throws Exception {
        try (InputStream inputStream = Files.newInputStream(docxFile);
             ZipInputStream zipInputStream = new ZipInputStream(inputStream)) {
            ZipEntry entry;
            while ((entry = zipInputStream.getNextEntry()) != null) {
                if ("word/document.xml".equals(entry.getName())) {
                    return new String(readAllBytes(zipInputStream), StandardCharsets.UTF_8);
                }
            }
        }
        return "";
    }

    /**
     * 根据 DOCX XML 段落和图片路径生成 Markdown 内容。
     */
    private String buildMarkdown(String docName, String documentXml, List<String> imagePaths) throws Exception {
        StringBuilder markdown = new StringBuilder();
        markdown.append("# ").append(docName).append(System.lineSeparator()).append(System.lineSeparator());
        if (documentXml == null || documentXml.isBlank()) {
            return markdown.toString();
        }

        Document document = parseXml(documentXml);
        NodeList paragraphs = document.getElementsByTagNameNS("*", "p");
        int imageIndex = 0;
        for (int index = 0; index < paragraphs.getLength(); index++) {
            Paragraph paragraph = parseParagraph((Element) paragraphs.item(index), imagePaths, imageIndex);
            imageIndex += paragraph.imagesUsed();
            if (!paragraph.markdown().isBlank()) {
                markdown.append(paragraph.markdown()).append(System.lineSeparator()).append(System.lineSeparator());
            }
        }
        return markdown.toString();
    }

    /**
     * 安全解析 DOCX 内部 XML 内容。
     */
    private Document parseXml(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(new InputSource(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))));
    }

    /**
     * 解析 DOCX 段落并把文本和图片转换为 Markdown 片段。
     */
    private Paragraph parseParagraph(Element paragraph, List<String> imagePaths, int imageStartIndex) {
        StringBuilder text = new StringBuilder();
        int imagesUsed = 0;
        NodeList runs = paragraph.getElementsByTagNameNS("*", "r");
        for (int index = 0; index < runs.getLength(); index++) {
            Element run = (Element) runs.item(index);
            appendRunText(run, text);
            if (containsImage(run) && imageStartIndex + imagesUsed < imagePaths.size()) {
                if (!text.isEmpty() && !Character.isWhitespace(text.charAt(text.length() - 1))) {
                    text.append(System.lineSeparator());
                }
                int imageNumber = imageStartIndex + imagesUsed + 1;
                text.append("![image-").append(String.format("%02d", imageNumber))
                        .append("](").append(imagePaths.get(imageNumber - 1)).append(")");
                imagesUsed++;
            }
        }
        return new Paragraph(text.toString().trim(), imagesUsed);
    }

    /**
     * 追加 DOCX run 节点中的文本内容。
     */
    private void appendRunText(Element run, StringBuilder text) {
        NodeList textNodes = run.getElementsByTagNameNS("*", "t");
        for (int index = 0; index < textNodes.getLength(); index++) {
            Node item = textNodes.item(index);
            text.append(item.getTextContent());
        }
    }

    /**
     * 判断 DOCX run 节点中是否包含图片资源。
     */
    private boolean containsImage(Element run) {
        return run.getElementsByTagNameNS("*", "drawing").getLength() > 0
                || run.getElementsByTagNameNS("*", "pict").getLength() > 0;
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
     * 从 DOCX 内部资源名称中提取文件扩展名。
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

    /**
     * 单个 DOCX 段落转换出的 Markdown 片段和图片消耗数量。
     */
    private record Paragraph(String markdown, int imagesUsed) {
    }
}

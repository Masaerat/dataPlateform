package com.example.dataplatform.documentdelivery.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.documentdelivery.domain.internal.DocumentPackageResult;
import com.example.dataplatform.documentdelivery.service.DocumentPackageService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 将已导出的文档目录和失败报告打包为 ZIP 文件。
 */
@Service
public class ZipDocumentPackageService implements DocumentPackageService {
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    /**
     * 创建 ZipDocumentPackageService 实例并注入所需依赖。
     */
    public ZipDocumentPackageService() {
        this(new ObjectMapper());
    }

    /**
     * 创建 ZipDocumentPackageService 实例并注入所需依赖。
     */
    public ZipDocumentPackageService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 将可交付文档和失败报告打包成 ZIP。
     */
    @Override
    public DocumentPackageResult packageExport(String deliveryId,
                                               String outputDirectory,
                                               List<DingtalkExportDocument> packageableDocuments,
                                               List<DingtalkExportDocument> failedDocuments) {
        Path outputRoot = Path.of(outputDirectory).toAbsolutePath().normalize();
        Path packageDirectory = outputRoot.resolve(".packages");
        Path packagePath = packageDirectory.resolve(deliveryId + ".zip");
        try {
            Files.createDirectories(packageDirectory);
            int packagedDocs = writeZip(packagePath, outputRoot, packageableDocuments, failedDocuments);
            if (packagedDocs == 0) {
                Files.deleteIfExists(packagePath);
                throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_PACKAGE_FAILED, "No packageable documents found");
            }
            return new DocumentPackageResult(packagePath, Files.size(packagePath), packagedDocs, failedDocuments.size());
        } catch (BusinessException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_PACKAGE_FAILED,
                    "Failed to package document delivery: " + exception.getMessage());
        }
    }

    /**
     * 写入交付 ZIP 的正文文件和失败报告。
     */
    private int writeZip(Path packagePath,
                         Path outputRoot,
                         List<DingtalkExportDocument> packageableDocuments,
                         List<DingtalkExportDocument> failedDocuments) throws IOException {
        int packagedDocs = 0;
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(packagePath))) {
            for (DingtalkExportDocument document : packageableDocuments) {
                if (document.getLocalPath() == null || document.getLocalPath().isBlank()) {
                    continue;
                }
                Path localPath = Path.of(document.getLocalPath()).toAbsolutePath().normalize();
                if (!Files.exists(localPath)) {
                    continue;
                }
                if (addPath(zip, outputRoot, document, localPath)) {
                    packagedDocs++;
                }
            }
            if (!failedDocuments.isEmpty()) {
                addFailureReport(zip, failedDocuments);
            }
        }
        return packagedDocs;
    }

    /**
     * 将文件或目录内容加入 ZIP 包。
     */
    private boolean addPath(ZipOutputStream zip,
                            Path outputRoot,
                            DingtalkExportDocument document,
                            Path localPath) throws IOException {
        if (Files.isRegularFile(localPath)) {
            addFile(zip, outputRoot, document, localPath, localPath);
            return true;
        }
        if (!Files.isDirectory(localPath)) {
            return false;
        }
        final boolean[] added = {false};
        try (var paths = Files.walk(localPath)) {
            for (Path file : paths.filter(Files::isRegularFile).toList()) {
                addFile(zip, outputRoot, document, localPath, file);
                added[0] = true;
            }
        }
        return added[0];
    }

    /**
     * 将单个文件写入 ZIP 包。
     */
    private void addFile(ZipOutputStream zip,
                         Path outputRoot,
                         DingtalkExportDocument document,
                         Path documentRoot,
                         Path file) throws IOException {
        String entryName = entryName(outputRoot, document, documentRoot, file);
        zip.putNextEntry(new ZipEntry(entryName));
        Files.copy(file, zip);
        zip.closeEntry();
    }

    /**
     * 计算文件在 ZIP 包中的相对条目名称。
     */
    private String entryName(Path outputRoot, DingtalkExportDocument document, Path documentRoot, Path file) {
        Path absoluteFile = file.toAbsolutePath().normalize();
        Path absoluteDocumentRoot = documentRoot.toAbsolutePath().normalize();
        Path relative = absoluteFile.startsWith(outputRoot)
                ? outputRoot.relativize(absoluteFile)
                : fallbackEntryPath(document, absoluteDocumentRoot, absoluteFile);
        return relative.toString().replace('\\', '/');
    }

    private Path fallbackEntryPath(DingtalkExportDocument document, Path documentRoot, Path file) {
        Path sourcePath = sourcePathEntry(document);
        if (Files.isDirectory(documentRoot) && file.startsWith(documentRoot)) {
            return sourcePath.resolve(documentRoot.relativize(file));
        }
        if (sourcePath.getFileName() == null) {
            return file.getFileName();
        }
        return sourcePath;
    }

    private Path sourcePathEntry(DingtalkExportDocument document) {
        List<String> segments = new ArrayList<>(parseSourcePath(document.getSourcePathJson()));
        if (segments.isEmpty() && document.getDocName() != null && !document.getDocName().isBlank()) {
            segments.add(document.getDocName());
        }
        Path path = Path.of("");
        for (String segment : segments) {
            if (segment != null && !segment.isBlank()) {
                path = path.resolve(segment);
            }
        }
        return path;
    }

    /**
     * 向交付 ZIP 中写入导出失败文档的诊断报告。
     */
    private void addFailureReport(ZipOutputStream zip, List<DingtalkExportDocument> failedDocuments) throws IOException {
        List<Map<String, Object>> failures = failedDocuments.stream()
                .map(this::toFailure)
                .toList();
        zip.putNextEntry(new ZipEntry("_failed-documents.json"));
        byte[] report = objectMapper.writerWithDefaultPrettyPrinter()
                .writeValueAsBytes(Map.of("failedDocuments", failures));
        zip.write(report);
        zip.closeEntry();
    }

    /**
     * 将失败文档转换为失败报告条目。
     */
    private Map<String, Object> toFailure(DingtalkExportDocument document) {
        Map<String, Object> failure = new LinkedHashMap<>();
        failure.put("docName", document.getDocName());
        failure.put("sourcePath", parseSourcePath(document.getSourcePathJson()));
        failure.put("errorCode", document.getErrorCode());
        failure.put("errorMessage", document.getErrorMessage());
        return failure;
    }

    /**
     * 解析文档来源路径 JSON，失败时返回空路径。
     */
    private List<String> parseSourcePath(String sourcePathJson) {
        if (sourcePathJson == null || sourcePathJson.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(sourcePathJson, STRING_LIST);
        } catch (IOException exception) {
            return List.of();
        }
    }
}

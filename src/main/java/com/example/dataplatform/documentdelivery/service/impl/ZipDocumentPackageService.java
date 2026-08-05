package com.example.dataplatform.documentdelivery.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DocumentDeliveryProperties;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.documentdelivery.domain.internal.DocumentPackageResult;
import com.example.dataplatform.documentdelivery.service.DocumentPackageService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    private final SafeZipEntryNamePolicy entryNamePolicy;
    private final DocumentDeliveryProperties properties;

    /**
     * 创建 ZipDocumentPackageService 实例并注入所需依赖。
     */
    public ZipDocumentPackageService() {
        this(new ObjectMapper(), new DocumentDeliveryProperties());
    }

    /**
     * 创建 ZipDocumentPackageService 实例并注入所需依赖。
     */
    public ZipDocumentPackageService(ObjectMapper objectMapper) {
        this(objectMapper, new DocumentDeliveryProperties());
    }

    public ZipDocumentPackageService(DocumentDeliveryProperties properties) {
        this(new ObjectMapper(), properties);
    }

    @Autowired
    public ZipDocumentPackageService(ObjectMapper objectMapper, DocumentDeliveryProperties properties) {
        this.objectMapper = objectMapper;
        this.entryNamePolicy = new SafeZipEntryNamePolicy(objectMapper);
        this.properties = properties;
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
        Path partPath = packageDirectory.resolve(deliveryId + ".zip.part");
        try {
            Files.createDirectories(packageDirectory);
            Files.deleteIfExists(partPath);
            int packagedDocs = writeZip(partPath, packageableDocuments, failedDocuments);
            if (packagedDocs == 0) {
                throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_PACKAGE_FAILED, "No packageable documents found");
            }
            publish(partPath, packagePath);
            return new DocumentPackageResult(packagePath, Files.size(packagePath), packagedDocs, failedDocuments.size());
        } catch (PackageLimitExceededException exception) {
            deletePartFile(partPath);
            throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_LIMIT_EXCEEDED,
                    "Document delivery package exceeds the configured size limit");
        } catch (BusinessException exception) {
            deletePartFile(partPath);
            throw exception;
        } catch (IOException exception) {
            deletePartFile(partPath);
            throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_PACKAGE_FAILED,
                    "Failed to package document delivery: " + exception.getMessage());
        } catch (RuntimeException exception) {
            deletePartFile(partPath);
            throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_PACKAGE_FAILED,
                    "Failed to package document delivery: " + exception.getMessage());
        }
    }

    /**
     * 写入交付 ZIP 的正文文件和失败报告。
     */
    private int writeZip(Path packagePath,
                         List<DingtalkExportDocument> packageableDocuments,
                         List<DingtalkExportDocument> failedDocuments) throws IOException {
        int packagedDocs = 0;
        Set<String> usedEntryNames = new HashSet<>();
        Set<String> usedDocumentRoots = new HashSet<>();
        if (!failedDocuments.isEmpty()) {
            usedEntryNames.add("_failed-documents.json");
        }
        try (OutputStream output = new LimitedOutputStream(Files.newOutputStream(packagePath),
                properties.getMaxPackageSizeBytes());
             ZipOutputStream zip = new ZipOutputStream(output)) {
            for (DingtalkExportDocument document : packageableDocuments) {
                if (document.getLocalPath() == null || document.getLocalPath().isBlank()) {
                    continue;
                }
                Path localPath = Path.of(document.getLocalPath()).toAbsolutePath().normalize();
                if (!Files.exists(localPath)) {
                    continue;
                }
                if (addPath(zip, document, localPath, usedDocumentRoots, usedEntryNames)) {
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
                            DingtalkExportDocument document,
                            Path localPath,
                            Set<String> usedDocumentRoots,
                            Set<String> usedEntryNames) throws IOException {
        List<Path> files;
        if (Files.isRegularFile(localPath)) {
            files = List.of(localPath);
        } else if (Files.isDirectory(localPath)) {
            try (var paths = Files.walk(localPath)) {
                files = paths.filter(Files::isRegularFile).toList();
            }
        } else {
            return false;
        }
        if (files.isEmpty()) {
            return false;
        }

        boolean appendUuid = reserveDocumentRoot(document, usedDocumentRoots);
        for (Path file : files) {
            Path relativeFile = Files.isDirectory(localPath) ? localPath.relativize(file) : Path.of("");
            addFile(zip, document, relativeFile, file, appendUuid, usedEntryNames);
        }
        return true;
    }

    /**
     * 将单个文件写入 ZIP 包。
     */
    private void addFile(ZipOutputStream zip,
                         DingtalkExportDocument document,
                         Path relativeFile,
                         Path file,
                         boolean appendUuid,
                         Set<String> usedEntryNames) throws IOException {
        String entryName = entryName(document, relativeFile, appendUuid, usedEntryNames);
        zip.putNextEntry(new ZipEntry(entryName));
        Files.copy(file, zip);
        zip.closeEntry();
    }

    private boolean reserveDocumentRoot(DingtalkExportDocument document, Set<String> usedDocumentRoots) {
        String root = entryNamePolicy.entryName(document, Path.of(""));
        if (usedDocumentRoots.add(root)) {
            return false;
        }
        String suffixedRoot = entryNamePolicy.entryNameWithUuidSuffix(document, Path.of(""));
        if (usedDocumentRoots.add(suffixedRoot)) {
            return true;
        }
        throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_PACKAGE_FAILED,
                "Unable to create a unique ZIP entry for document: " + document.getDentryUuid());
    }

    private String entryName(DingtalkExportDocument document,
                             Path relativeFile,
                             boolean appendUuid,
                             Set<String> usedEntryNames) {
        String entryName = appendUuid
                ? entryNamePolicy.entryNameWithUuidSuffix(document, relativeFile)
                : entryNamePolicy.entryName(document, relativeFile);
        if (!usedEntryNames.add(entryName)) {
            throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_PACKAGE_FAILED,
                    "Unable to create a unique ZIP entry for document: " + document.getDentryUuid());
        }
        return entryName;
    }

    private void publish(Path partPath, Path packagePath) throws IOException {
        try {
            Files.move(partPath, packagePath,
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(partPath, packagePath, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void deletePartFile(Path partPath) {
        try {
            Files.deleteIfExists(partPath);
        } catch (IOException ignored) {
            // 保留原始打包异常，残留临时文件由生命周期清理任务兜底。
        }
    }

    private static class PackageLimitExceededException extends IOException {
        private PackageLimitExceededException(long maxPackageSizeBytes) {
            super("Document delivery package exceeds " + maxPackageSizeBytes + " bytes");
        }
    }

    private static class LimitedOutputStream extends FilterOutputStream {
        private final long maxPackageSizeBytes;
        private long written;

        private LimitedOutputStream(OutputStream output, long maxPackageSizeBytes) {
            super(output);
            this.maxPackageSizeBytes = maxPackageSizeBytes;
        }

        @Override
        public void write(int value) throws IOException {
            ensureCapacity(1);
            out.write(value);
            written++;
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            ensureCapacity(length);
            out.write(bytes, offset, length);
            written += length;
        }

        private void ensureCapacity(int length) throws PackageLimitExceededException {
            if (maxPackageSizeBytes < 0 || written > maxPackageSizeBytes - length) {
                throw new PackageLimitExceededException(maxPackageSizeBytes);
            }
        }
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

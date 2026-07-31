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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
public class ZipDocumentPackageService implements DocumentPackageService {
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    public ZipDocumentPackageService() {
        this(new ObjectMapper());
    }

    public ZipDocumentPackageService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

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
                if (addPath(zip, outputRoot, localPath)) {
                    packagedDocs++;
                }
            }
            if (!failedDocuments.isEmpty()) {
                addFailureReport(zip, failedDocuments);
            }
        }
        return packagedDocs;
    }

    private boolean addPath(ZipOutputStream zip, Path outputRoot, Path localPath) throws IOException {
        if (Files.isRegularFile(localPath)) {
            addFile(zip, outputRoot, localPath);
            return true;
        }
        if (!Files.isDirectory(localPath)) {
            return false;
        }
        final boolean[] added = {false};
        try (var paths = Files.walk(localPath)) {
            for (Path file : paths.filter(Files::isRegularFile).toList()) {
                addFile(zip, outputRoot, file);
                added[0] = true;
            }
        }
        return added[0];
    }

    private void addFile(ZipOutputStream zip, Path outputRoot, Path file) throws IOException {
        String entryName = entryName(outputRoot, file);
        zip.putNextEntry(new ZipEntry(entryName));
        Files.copy(file, zip);
        zip.closeEntry();
    }

    private String entryName(Path outputRoot, Path file) {
        Path absoluteFile = file.toAbsolutePath().normalize();
        Path relative = absoluteFile.startsWith(outputRoot)
                ? outputRoot.relativize(absoluteFile)
                : absoluteFile.getFileName();
        return relative.toString().replace('\\', '/');
    }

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

    private Map<String, Object> toFailure(DingtalkExportDocument document) {
        Map<String, Object> failure = new LinkedHashMap<>();
        failure.put("docName", document.getDocName());
        failure.put("sourcePath", parseSourcePath(document.getSourcePathJson()));
        failure.put("errorCode", document.getErrorCode());
        failure.put("errorMessage", document.getErrorMessage());
        return failure;
    }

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

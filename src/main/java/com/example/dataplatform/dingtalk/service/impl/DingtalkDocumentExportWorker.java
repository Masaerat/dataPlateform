package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.component.document.DocxImageExtractor;
import com.example.dataplatform.component.document.MarkdownImageLocalizer;
import com.example.dataplatform.component.file.LocalExportWriter;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.client.DingtalkClient;
import com.example.dataplatform.dingtalk.client.response.DingtalkExportTaskResult;
import com.example.dataplatform.dingtalk.domain.internal.MarkdownConversionResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

@Service
public class DingtalkDocumentExportWorker {
    private final DingtalkClient dingtalkClient;
    private final LocalExportWriter writer;
    private final DocxImageExtractor imageExtractor;
    private final MarkdownImageLocalizer imageLocalizer;
    private final Duration pollInterval;
    private final Duration pollTimeout;

    @Autowired
    public DingtalkDocumentExportWorker(DingtalkClient dingtalkClient,
                                               LocalExportWriter writer,
                                               DocxImageExtractor imageExtractor,
                                               MarkdownImageLocalizer imageLocalizer,
                                               DingtalkExportProperties properties) {
        this(dingtalkClient, writer, imageExtractor, imageLocalizer,
                Duration.ofSeconds(properties.getExportPollIntervalSeconds()),
                Duration.ofSeconds(properties.getExportPollTimeoutSeconds()));
    }

    public DingtalkDocumentExportWorker(DingtalkClient dingtalkClient,
                                               LocalExportWriter writer,
                                               DocxImageExtractor imageExtractor,
                                               MarkdownImageLocalizer imageLocalizer,
                                               Duration pollInterval,
                                               Duration pollTimeout) {
        this.dingtalkClient = dingtalkClient;
        this.writer = writer;
        this.imageExtractor = imageExtractor;
        this.imageLocalizer = imageLocalizer;
        this.pollInterval = pollInterval;
        this.pollTimeout = pollTimeout;
    }

    
    public DingtalkExportDocument exportDocument(String operatorId, DingtalkExportDocument document, Path jobOutputRoot) {
        document.setStatus(DingtalkExportDocumentStatus.RUNNING);
        document.setStartedAt(LocalDateTime.now());
        try {
            Path documentDirectory = writer.resolveDocumentDirectory(
                    jobOutputRoot,
                    parseSourcePath(document.getSourcePathJson(), document.getDocName())
            );
            String markdown = exportMarkdown(operatorId, document);
            List<String> localImagePaths = exportDocxImages(operatorId, document, documentDirectory);
            var localized = imageLocalizer.localize(markdown, localImagePaths);
            var conversion = new MarkdownConversionResult(localized.markdown(), localized.imagesLinked(), localized.warnings());
            writer.writeDocument(documentDirectory, document.getDocName(), document.getDentryUuid(), conversion);
            document.setLocalPath(documentDirectory.toString());
            document.setStatus(DingtalkExportDocumentStatus.SUCCESS);
            document.setFinishedAt(LocalDateTime.now());
            return document;
        } catch (Exception exception) {
            document.setStatus(DingtalkExportDocumentStatus.FAILED);
            document.setErrorCode(exception instanceof BusinessException businessException
                    ? businessException.getErrorCode().name()
                    : ErrorCode.DINGTALK_EXPORT_FAILED.name());
            document.setErrorMessage(exception.getMessage());
            document.setFinishedAt(LocalDateTime.now());
            return document;
        }
    }

    private String exportMarkdown(String operatorId, DingtalkExportDocument document) throws Exception {
        var submitResult = dingtalkClient.submitExport(operatorId, document.getDentryUuid(), "markdown");
        document.setDingtalkTaskId(submitResult.taskId());
        String downloadUrl = submitResult.downloadUrl() != null
                ? submitResult.downloadUrl()
                : waitForDownloadUrl(operatorId, document);
        Path tempMarkdown = Files.createTempFile("dingtalk-", ".md");
        dingtalkClient.downloadFile(downloadUrl, tempMarkdown);
        String markdown = Files.readString(tempMarkdown);
        if (markdown == null || markdown.isBlank()) {
            throw new BusinessException(ErrorCode.DINGTALK_DOWNLOAD_FAILED, "Downloaded Markdown is empty");
        }
        return markdown;
    }

    private List<String> exportDocxImages(String operatorId, DingtalkExportDocument document, Path documentDirectory) throws Exception {
        var submitResult = dingtalkClient.submitExport(operatorId, document.getDentryUuid(), "docx");
        document.setDingtalkTaskId(submitResult.taskId());
        String downloadUrl = submitResult.downloadUrl() != null
                ? submitResult.downloadUrl()
                : waitForDownloadUrl(operatorId, document);
        Path tempDocx = Files.createTempFile("dingtalk-", ".docx");
        dingtalkClient.downloadFile(downloadUrl, tempDocx);
        return imageExtractor.extractImages(tempDocx, documentDirectory);
    }

    private String waitForDownloadUrl(String operatorId, DingtalkExportDocument document) throws InterruptedException {
        long deadline = System.nanoTime() + pollTimeout.toNanos();
        while (System.nanoTime() < deadline) {
            DingtalkExportTaskResult result = dingtalkClient.queryExportTask(operatorId, document.getDingtalkTaskId());
            if (result.isSuccess()) {
                return result.downloadUrl();
            }
            if (result.isFailed()) {
                throw new BusinessException(ErrorCode.DINGTALK_EXPORT_FAILED, result.errorMessage());
            }
            Thread.sleep(pollInterval.toMillis());
        }
        throw new BusinessException(ErrorCode.DINGTALK_EXPORT_TIMEOUT, "DingTalk export task timed out: " + document.getDingtalkTaskId());
    }

    private List<String> parseSourcePath(String sourcePathJson, String fallbackDocName) {
        if (sourcePathJson == null || sourcePathJson.isBlank()) {
            return List.of(fallbackDocName);
        }
        String trimmed = sourcePathJson.trim();
        if (!trimmed.startsWith("[") || !trimmed.endsWith("]")) {
            return List.of(fallbackDocName);
        }
        String body = trimmed.substring(1, trimmed.length() - 1).trim();
        if (body.isEmpty()) {
            return List.of(fallbackDocName);
        }
        List<String> values = Arrays.stream(body.split(","))
                .map(value -> value.trim().replaceAll("^\"|\"$", ""))
                .filter(value -> !value.isBlank())
                .toList();
        return values.isEmpty() ? List.of(fallbackDocName) : values;
    }
}

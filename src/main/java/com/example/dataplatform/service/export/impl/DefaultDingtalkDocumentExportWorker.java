package com.example.dataplatform.service.export.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.entity.DingtalkExportDocument;
import com.example.dataplatform.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.service.dingtalk.DingtalkClient;
import com.example.dataplatform.service.dingtalk.model.DingtalkExportTaskResult;
import com.example.dataplatform.service.export.DingtalkDocumentExportWorker;
import com.example.dataplatform.service.export.DocxToMarkdownConverter;
import com.example.dataplatform.service.export.LocalExportWriter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

@Service
public class DefaultDingtalkDocumentExportWorker implements DingtalkDocumentExportWorker {
    private final DingtalkClient dingtalkClient;
    private final DocxToMarkdownConverter converter;
    private final LocalExportWriter writer;
    private final Duration pollInterval;
    private final Duration pollTimeout;

    @Autowired
    public DefaultDingtalkDocumentExportWorker(DingtalkClient dingtalkClient,
                                               DocxToMarkdownConverter converter,
                                               LocalExportWriter writer,
                                               DingtalkExportProperties properties) {
        this(dingtalkClient, converter, writer,
                Duration.ofSeconds(properties.getExportPollIntervalSeconds()),
                Duration.ofSeconds(properties.getExportPollTimeoutSeconds()));
    }

    public DefaultDingtalkDocumentExportWorker(DingtalkClient dingtalkClient,
                                               DocxToMarkdownConverter converter,
                                               LocalExportWriter writer,
                                               Duration pollInterval,
                                               Duration pollTimeout) {
        this.dingtalkClient = dingtalkClient;
        this.converter = converter;
        this.writer = writer;
        this.pollInterval = pollInterval;
        this.pollTimeout = pollTimeout;
    }

    @Override
    public DingtalkExportDocument exportDocument(String operatorId, DingtalkExportDocument document, Path jobOutputRoot) {
        document.setStatus(DingtalkExportDocumentStatus.RUNNING);
        document.setStartedAt(LocalDateTime.now());
        try {
            var submitResult = dingtalkClient.submitDocxExport(operatorId, document.getDentryUuid());
            document.setDingtalkTaskId(submitResult.taskId());
            String downloadUrl = submitResult.downloadUrl() != null
                    ? submitResult.downloadUrl()
                    : waitForDownloadUrl(operatorId, document);
            Path tempDocx = Files.createTempFile("dingtalk-", ".docx");
            dingtalkClient.downloadFile(downloadUrl, tempDocx);
            Path documentDirectory = writer.resolveDocumentDirectory(
                    jobOutputRoot,
                    parseSourcePath(document.getSourcePathJson(), document.getDocName())
            );
            var conversion = converter.convert(tempDocx, documentDirectory, document.getDocName(), document.getDentryUuid());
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

package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.common.util.SafePathUtil;
import com.example.dataplatform.component.document.DocxImageExtractor;
import com.example.dataplatform.component.document.MarkdownImageLocalizer;
import com.example.dataplatform.component.file.LocalExportWriter;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.client.DingtalkClient;
import com.example.dataplatform.dingtalk.client.response.DingtalkExportTaskResult;
import com.example.dataplatform.dingtalk.domain.internal.MarkdownConversionResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
public class DingtalkDocumentExportWorker {
    private static final Pattern MARKDOWN_LINK = Pattern.compile("(?<!!)\\[([^]]+)]\\((\\S+)(?:\\s+\"[^\"]*\")?\\)");
    private static final Pattern DENTRY_UUID_QUERY = Pattern.compile("(?:^|[?&])(dentryUuid|dentryId|nodeId)=([^&#]+)");
    private static final Pattern DINGTALK_NODE_PATH = Pattern.compile("/i/nodes/([^/?#]+)");
    private static final Pattern EXPORT_FORMAT_HINT = Pattern.compile("can only be exported as ([a-zA-Z0-9]+)");
    private static final Set<String> UNSUPPORTED_TOP_LEVEL_EXTENSIONS = Set.of(".able", ".amind", ".dlink");

    private final DingtalkClient dingtalkClient;
    private final LocalExportWriter writer;
    private final DocxImageExtractor imageExtractor;
    private final MarkdownImageLocalizer imageLocalizer;
    private final Duration pollInterval;
    private final Duration pollTimeout;
    private final int maxRetryCount;
    private final Duration retryInitialDelay;
    private final Duration retryMaxDelay;

    @Autowired
    public DingtalkDocumentExportWorker(DingtalkClient dingtalkClient,
                                               LocalExportWriter writer,
                                               DocxImageExtractor imageExtractor,
                                               MarkdownImageLocalizer imageLocalizer,
                                               DingtalkExportProperties properties) {
        this(dingtalkClient, writer, imageExtractor, imageLocalizer,
                Duration.ofSeconds(properties.getExportPollIntervalSeconds()),
                Duration.ofSeconds(properties.getExportPollTimeoutSeconds()),
                properties.getExportMaxRetryCount(),
                Duration.ofSeconds(properties.getRetryInitialDelaySeconds()),
                Duration.ofSeconds(properties.getRetryMaxDelaySeconds()));
    }

    public DingtalkDocumentExportWorker(DingtalkClient dingtalkClient,
                                               LocalExportWriter writer,
                                               DocxImageExtractor imageExtractor,
                                               MarkdownImageLocalizer imageLocalizer,
                                               Duration pollInterval,
                                               Duration pollTimeout) {
        this(dingtalkClient, writer, imageExtractor, imageLocalizer, pollInterval, pollTimeout,
                0, Duration.ZERO, Duration.ZERO);
    }

    public DingtalkDocumentExportWorker(DingtalkClient dingtalkClient,
                                               LocalExportWriter writer,
                                               DocxImageExtractor imageExtractor,
                                               MarkdownImageLocalizer imageLocalizer,
                                               Duration pollInterval,
                                               Duration pollTimeout,
                                               int maxRetryCount,
                                               Duration retryInitialDelay,
                                               Duration retryMaxDelay) {
        this.dingtalkClient = dingtalkClient;
        this.writer = writer;
        this.imageExtractor = imageExtractor;
        this.imageLocalizer = imageLocalizer;
        this.pollInterval = pollInterval;
        this.pollTimeout = pollTimeout;
        this.maxRetryCount = Math.max(0, maxRetryCount);
        this.retryInitialDelay = retryInitialDelay == null || retryInitialDelay.isNegative() ? Duration.ZERO : retryInitialDelay;
        this.retryMaxDelay = retryMaxDelay == null || retryMaxDelay.isNegative() ? Duration.ZERO : retryMaxDelay;
    }

    
    public DingtalkExportDocument exportDocument(String operatorId, DingtalkExportDocument document, Path jobOutputRoot) {
        document.setStatus(DingtalkExportDocumentStatus.RUNNING);
        document.setStartedAt(LocalDateTime.now());
        document.setMaxRetryCount(maxRetryCount);
        document.setRetryCount(document.getRetryCount() == null ? 0 : document.getRetryCount());
        log.debug("Started DingTalk document export, jobId={}, dentryUuid={}, docName={}, maxRetryCount={}",
                document.getJobId(), document.getDentryUuid(), document.getDocName(), maxRetryCount);
        for (int attempt = 0; attempt <= maxRetryCount; attempt++) {
            try {
                log.debug("Attempting DingTalk document export, jobId={}, dentryUuid={}, docName={}, attempt={}",
                        document.getJobId(), document.getDentryUuid(), document.getDocName(), attempt + 1);
                return exportDocumentAttempt(operatorId, document, jobOutputRoot);
            } catch (Exception exception) {
                if (attempt < maxRetryCount && isRetryable(exception)) {
                    document.setRetryCount(attempt + 1);
                    Duration delay = retryDelay(attempt);
                    log.warn("Retrying DingTalk document export, jobId={}, dentryUuid={}, docName={}, attempt={}, nextDelayMs={}, errorType={}, message={}",
                            document.getJobId(), document.getDentryUuid(), document.getDocName(), attempt + 1,
                            delay.toMillis(), exception.getClass().getSimpleName(), exception.getMessage());
                    sleepBeforeRetry(delay);
                    continue;
                }
                document.setStatus(DingtalkExportDocumentStatus.FAILED);
                document.setErrorCode(exception instanceof BusinessException businessException
                        ? businessException.getErrorCode().name()
                        : ErrorCode.DINGTALK_EXPORT_FAILED.name());
                document.setErrorMessage(exception.getMessage() == null ? exception.toString() : exception.getMessage());
                document.setFinishedAt(LocalDateTime.now());
                log.error("Failed DingTalk document export after retries, jobId={}, dentryUuid={}, docName={}, retryCount={}, errorCode={}, message={}",
                        document.getJobId(), document.getDentryUuid(), document.getDocName(), document.getRetryCount(),
                        document.getErrorCode(), document.getErrorMessage(), exception);
                return document;
            }
        }
        return document;
    }

    private DingtalkExportDocument exportDocumentAttempt(String operatorId, DingtalkExportDocument document, Path jobOutputRoot) throws Exception {
        Path documentDirectory = resolveDocumentDirectory(document, jobOutputRoot);
        writer.prepareDocumentDirectory(documentDirectory);
        var conversion = exportDocumentContent(
                operatorId,
                document.getDentryUuid(),
                document.getDocName(),
                documentDirectory,
                document::setDingtalkTaskId,
                new HashSet<>(Set.of(document.getDentryUuid()))
        );
        writer.writeDocument(documentDirectory, document.getDocName(), document.getDentryUuid(), conversion);
        document.setLocalPath(documentDirectory.toString());
        document.setStatus(DingtalkExportDocumentStatus.SUCCESS);
        document.setFinishedAt(LocalDateTime.now());
        log.debug("Finished DingTalk document export, jobId={}, dentryUuid={}, docName={}, localPath={}",
                document.getJobId(), document.getDentryUuid(), document.getDocName(), document.getLocalPath());
        return document;
    }

    private boolean isRetryable(Exception exception) {
        if (exception instanceof BusinessException businessException) {
            ErrorCode code = businessException.getErrorCode();
            if (code == ErrorCode.DINGTALK_DOWNLOAD_FAILED || code == ErrorCode.DINGTALK_EXPORT_TIMEOUT) {
                return true;
            }
            if (code == ErrorCode.DINGTALK_EXPORT_FAILED) {
                String message = exception.getMessage() == null ? "" : exception.getMessage().toLowerCase(Locale.ROOT);
                return !message.contains("unsupported")
                        && !message.contains("invalidparameter")
                        && !message.contains("permission")
                        && !message.contains("not found");
            }
            return false;
        }
        String message = exception.getMessage() == null ? "" : exception.getMessage().toLowerCase(Locale.ROOT);
        return message.contains("timeout")
                || message.contains("timed out")
                || message.contains("connection")
                || message.contains("reset")
                || message.contains("temporar");
    }

    private void sleepBeforeRetry(Duration delay) {
        if (delay.isZero()) {
            return;
        }
        try {
            Thread.sleep(delay.toMillis());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private Duration retryDelay(int attempt) {
        if (retryInitialDelay.isZero()) {
            return Duration.ZERO;
        }
        long multiplier = 1L << Math.min(attempt, 10);
        long millis = retryInitialDelay.toMillis() * multiplier;
        if (!retryMaxDelay.isZero()) {
            millis = Math.min(millis, retryMaxDelay.toMillis());
        }
        return Duration.ofMillis(Math.max(0, millis));
    }

    private Path resolveDocumentDirectory(DingtalkExportDocument document, Path jobOutputRoot) {
        if (document.getLocalPath() != null && !document.getLocalPath().isBlank()) {
            return Path.of(document.getLocalPath());
        }
        return writer.resolveDocumentDirectory(
                jobOutputRoot,
                parseSourcePath(document.getSourcePathJson(), document.getDocName())
        );
    }

    private MarkdownConversionResult exportDocumentContent(String operatorId,
                                                           String dentryUuid,
                                                           String docName,
                                                           Path documentDirectory,
                                                           Consumer<String> taskIdConsumer,
                                                           Set<String> visitingDentryUuids) throws Exception {
        String directAttachmentFormat = directAttachmentFormat(docName);
        String extension = extensionOf(docName);
        if (visitingDentryUuids.size() == 1 && extension != null && UNSUPPORTED_TOP_LEVEL_EXTENSIONS.contains(extension)) {
            throw new BusinessException(ErrorCode.DINGTALK_EXPORT_FAILED,
                    "Unsupported DingTalk file extension: " + extension + ". Current export API only supports adoc/axls and common downloadable formats.");
        }
        if (visitingDentryUuids.size() == 1 && directAttachmentFormat != null) {
            log.debug("Exporting DingTalk document as direct attachment, dentryUuid={}, docName={}, targetFormat={}",
                    dentryUuid, docName, directAttachmentFormat);
            return exportTopLevelAttachment(operatorId, documentDirectory, docName, dentryUuid,
                    directAttachmentFormat, taskIdConsumer,
                    "Document type was detected from file extension; downloaded attachment directly.");
        }
        String markdown;
        try {
            markdown = exportMarkdown(operatorId, dentryUuid, taskIdConsumer);
        } catch (Exception exception) {
            if (visitingDentryUuids.size() == 1) {
                MarkdownConversionResult attachmentResult = exportTopLevelAttachmentFromHint(
                        operatorId, documentDirectory, docName, dentryUuid, exception, taskIdConsumer);
                if (attachmentResult != null) {
                    return attachmentResult;
                }
            }
            throw exception;
        }
        List<String> localImagePaths = exportDocxImages(operatorId, dentryUuid, documentDirectory, taskIdConsumer);
        var localized = imageLocalizer.localize(markdown, localImagePaths);
        var references = localizeReferencedDocuments(operatorId, localized.markdown(), documentDirectory, visitingDentryUuids);

        List<String> warnings = new ArrayList<>();
        warnings.addAll(localized.warnings());
        warnings.addAll(references.warnings());
        return new MarkdownConversionResult(references.markdown(), localized.imagesLinked(), warnings);
    }

    private MarkdownConversionResult exportTopLevelAttachmentFromHint(String operatorId,
                                                                      Path documentDirectory,
                                                                      String docName,
                                                                      String dentryUuid,
                                                                      Exception sourceException,
                                                                      Consumer<String> taskIdConsumer) throws Exception {
        String targetFormat = extractExportFormatHint(sourceException.getMessage());
        if (targetFormat == null) {
            return null;
        }
        log.warn("Falling back to DingTalk top-level attachment export, dentryUuid={}, docName={}, targetFormat={}, sourceMessage={}",
                dentryUuid, docName, targetFormat, sourceException.getMessage());
        return exportTopLevelAttachment(operatorId, documentDirectory, docName, dentryUuid, targetFormat, taskIdConsumer,
                "Document is not exportable as Markdown; downloaded attachment instead.");
    }

    private MarkdownConversionResult exportTopLevelAttachment(String operatorId,
                                                              Path documentDirectory,
                                                              String docName,
                                                              String dentryUuid,
                                                              String targetFormat,
                                                              Consumer<String> taskIdConsumer,
                                                              String warning) throws Exception {
        String replacementHref = exportDingtalkTopLevelFile(
                operatorId, documentDirectory, docName, dentryUuid, targetFormat, taskIdConsumer);
        return topLevelAttachmentResult(docName, replacementHref, warning);
    }

    private MarkdownConversionResult topLevelAttachmentResult(String docName, String replacementHref, String warning) {
        String fileName = replacementHref.substring(replacementHref.lastIndexOf('/') + 1);
        String markdown = "# " + docName + "\n\n[" + fileName + "](" + replacementHref + ")\n";
        List<String> warnings = List.of(warning);
        return new MarkdownConversionResult(markdown, 0, warnings);
    }

    private String exportMarkdown(String operatorId, String dentryUuid, Consumer<String> taskIdConsumer) throws Exception {
        var submitResult = dingtalkClient.submitExport(operatorId, dentryUuid, "markdown");
        taskIdConsumer.accept(submitResult.taskId());
        String downloadUrl = submitResult.downloadUrl() != null
                ? submitResult.downloadUrl()
                : waitForDownloadUrl(operatorId, submitResult.taskId());
        Path tempMarkdown = Files.createTempFile("dingtalk-", ".md");
        dingtalkClient.downloadFile(downloadUrl, tempMarkdown);
        String markdown = Files.readString(tempMarkdown);
        if (markdown == null || markdown.isBlank()) {
            throw new BusinessException(ErrorCode.DINGTALK_DOWNLOAD_FAILED, "Downloaded Markdown is empty");
        }
        return markdown;
    }

    private List<String> exportDocxImages(String operatorId,
                                          String dentryUuid,
                                          Path documentDirectory,
                                          Consumer<String> taskIdConsumer) throws Exception {
        var submitResult = dingtalkClient.submitExport(operatorId, dentryUuid, "docx");
        taskIdConsumer.accept(submitResult.taskId());
        String downloadUrl = submitResult.downloadUrl() != null
                ? submitResult.downloadUrl()
                : waitForDownloadUrl(operatorId, submitResult.taskId());
        Path tempDocx = Files.createTempFile("dingtalk-", ".docx");
        dingtalkClient.downloadFile(downloadUrl, tempDocx);
        return imageExtractor.extractImages(tempDocx, documentDirectory);
    }

    private MarkdownReferenceLocalization localizeReferencedDocuments(String operatorId,
                                                                      String markdown,
                                                                      Path documentDirectory,
                                                                      Set<String> visitingDentryUuids) {
        Matcher matcher = MARKDOWN_LINK.matcher(markdown);
        StringBuilder rewritten = new StringBuilder();
        List<String> warnings = new ArrayList<>();
        while (matcher.find()) {
            String label = matcher.group(1);
            String href = matcher.group(2);
            String dentryUuid = extractDentryUuid(href);
            if ((dentryUuid == null || dentryUuid.isBlank()) && !isDownloadableAttachmentLink(label, href)) {
                continue;
            }

            String replacementHref = null;
            if (dentryUuid != null && !dentryUuid.isBlank() && !visitingDentryUuids.contains(dentryUuid)) {
                try {
                    replacementHref = exportReferencedDocument(operatorId, documentDirectory, visitingDentryUuids, label, dentryUuid);
                } catch (Exception exception) {
                    warnings.add("Referenced document export failed, trying attachment download: " + label + " (" + exception.getMessage() + ")");
                    log.warn("Referenced DingTalk document export failed, label={}, dentryUuid={}, message={}",
                            label, dentryUuid, exception.getMessage());
                    try {
                        replacementHref = exportDingtalkAttachmentFromHint(operatorId, documentDirectory, label, dentryUuid, exception);
                    } catch (Exception attachmentException) {
                        warnings.add("DingTalk attachment export failed: " + label + " (" + attachmentException.getMessage() + ")");
                    }
                }
            }
            if (replacementHref == null && isDownloadableAttachmentLink(label, href)) {
                try {
                    replacementHref = downloadAttachment(documentDirectory, label, href);
                } catch (Exception exception) {
                    warnings.add("Attachment download failed: " + label + " (" + exception.getMessage() + ")");
                    log.warn("DingTalk attachment download failed, label={}, hrefHost={}, message={}",
                            label, safeHost(href), exception.getMessage());
                }
            }
            if (replacementHref != null) {
                matcher.appendReplacement(rewritten,
                        Matcher.quoteReplacement("[" + label + "](" + replacementHref + ")"));
            }
        }
        matcher.appendTail(rewritten);
        return new MarkdownReferenceLocalization(rewritten.toString(), warnings);
    }

    private String exportReferencedDocument(String operatorId,
                                            Path documentDirectory,
                                            Set<String> visitingDentryUuids,
                                            String label,
                                            String dentryUuid) throws Exception {
        Path referenceDirectory = documentDirectory.resolve("references").resolve(SafePathUtil.sanitizeName(label));
        writer.prepareDocumentDirectory(referenceDirectory);
        visitingDentryUuids.add(dentryUuid);
        try {
            var referenced = exportDocumentContent(operatorId, dentryUuid, label, referenceDirectory, taskId -> {
            }, visitingDentryUuids);
            writer.writeDocument(referenceDirectory, label, dentryUuid, referenced);
            return "references/" + SafePathUtil.sanitizeName(label) + "/README.md";
        } finally {
            visitingDentryUuids.remove(dentryUuid);
        }
    }

    private String downloadAttachment(Path documentDirectory, String label, String href) throws Exception {
        Path attachmentsDirectory = documentDirectory.resolve("attachments");
        Files.createDirectories(attachmentsDirectory);
        String fileName = uniqueFileName(attachmentsDirectory, attachmentFileName(label, href));
        Path targetFile = attachmentsDirectory.resolve(fileName);
        dingtalkClient.downloadFile(href, targetFile);
        return "attachments/" + fileName;
    }

    private String exportDingtalkAttachmentFromHint(String operatorId,
                                                    Path documentDirectory,
                                                    String label,
                                                    String dentryUuid,
                                                    Exception sourceException) throws Exception {
        return exportDingtalkAttachmentFromHint(operatorId, documentDirectory, label, dentryUuid, sourceException, taskId -> {
        });
    }

    private String exportDingtalkAttachmentFromHint(String operatorId,
                                                    Path documentDirectory,
                                                    String label,
                                                    String dentryUuid,
                                                    Exception sourceException,
                                                    Consumer<String> taskIdConsumer) throws Exception {
        String targetFormat = extractExportFormatHint(sourceException.getMessage());
        if (targetFormat == null) {
            return null;
        }
        return exportDingtalkAttachment(operatorId, documentDirectory, label, dentryUuid, targetFormat, taskIdConsumer);
    }

    private String exportDingtalkAttachment(String operatorId,
                                            Path documentDirectory,
                                            String label,
                                            String dentryUuid,
                                            String targetFormat,
                                            Consumer<String> taskIdConsumer) throws Exception {
        var submitResult = dingtalkClient.submitExport(operatorId, dentryUuid, targetFormat);
        taskIdConsumer.accept(submitResult.taskId());
        String downloadUrl = submitResult.downloadUrl() != null
                ? submitResult.downloadUrl()
                : waitForDownloadUrl(operatorId, submitResult.taskId());

        Path attachmentsDirectory = documentDirectory.resolve("attachments");
        Files.createDirectories(attachmentsDirectory);
        String fileName = attachmentFileNameWithExtension(label, targetFormat);
        fileName = uniqueFileName(attachmentsDirectory, fileName);
        dingtalkClient.downloadFile(downloadUrl, attachmentsDirectory.resolve(fileName));
        return "attachments/" + fileName;
    }

    private String exportDingtalkTopLevelFile(String operatorId,
                                              Path documentDirectory,
                                              String label,
                                              String dentryUuid,
                                              String targetFormat,
                                              Consumer<String> taskIdConsumer) throws Exception {
        var submitResult = dingtalkClient.submitExport(operatorId, dentryUuid, targetFormat);
        taskIdConsumer.accept(submitResult.taskId());
        String downloadUrl = submitResult.downloadUrl() != null
                ? submitResult.downloadUrl()
                : waitForDownloadUrl(operatorId, submitResult.taskId());

        String fileName = attachmentFileNameWithExtension(label, targetFormat);
        dingtalkClient.downloadFile(downloadUrl, documentDirectory.resolve(fileName));
        return fileName;
    }

    private String directAttachmentFormat(String docName) {
        String extension = extensionOf(docName);
        if (extension == null) {
            return null;
        }
        return switch (extension) {
            case ".xlsx" -> "xlsx";
            case ".xls" -> "xls";
            case ".axls" -> "xlsx";
            case ".csv" -> "csv";
            case ".pdf" -> "pdf";
            case ".ppt" -> "ppt";
            case ".pptx" -> "pptx";
            case ".zip" -> "zip";
            case ".rar" -> "rar";
            case ".7z" -> "7z";
            default -> null;
        };
    }

    private String extractDentryUuid(String href) {
        try {
            String decoded = URLDecoder.decode(href, StandardCharsets.UTF_8);
            Matcher matcher = DENTRY_UUID_QUERY.matcher(decoded);
            if (matcher.find()) {
                return matcher.group(2);
            }
            matcher = DINGTALK_NODE_PATH.matcher(decoded);
            return matcher.find() ? matcher.group(1) : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private String extractExportFormatHint(String message) {
        if (message == null) {
            return null;
        }
        Matcher matcher = EXPORT_FORMAT_HINT.matcher(message);
        return matcher.find() ? matcher.group(1).toLowerCase(Locale.ROOT) : null;
    }

    private boolean isDownloadableAttachmentLink(String label, String href) {
        if (!isHttpLink(href)) {
            return false;
        }
        String fileName = attachmentFileName(label, href);
        String extension = extensionOf(fileName);
        return extension != null && !Set.of(".md", ".markdown", ".html", ".htm").contains(extension);
    }

    private boolean isHttpLink(String href) {
        String lower = href.toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private String safeHost(String href) {
        try {
            URI uri = URI.create(href);
            return uri.getHost();
        } catch (Exception exception) {
            return "invalid-uri";
        }
    }

    private String attachmentFileName(String label, String href) {
        String fromHref = fileNameFromHref(href);
        if (extensionOf(fromHref) != null) {
            return SafePathUtil.sanitizeName(fromHref);
        }
        if (extensionOf(label) != null) {
            return SafePathUtil.sanitizeName(label);
        }
        return SafePathUtil.sanitizeName(label);
    }

    private String attachmentFileNameWithExtension(String label, String extension) {
        String safeLabel = SafePathUtil.sanitizeName(label);
        String normalizedExtension = extension.startsWith(".") ? extension.toLowerCase(Locale.ROOT) : "." + extension.toLowerCase(Locale.ROOT);
        String existingExtension = extensionOf(safeLabel);
        if (existingExtension == null) {
            return safeLabel + normalizedExtension;
        }
        if (".axls".equals(existingExtension) && ".xlsx".equals(normalizedExtension)) {
            return safeLabel.substring(0, safeLabel.length() - existingExtension.length()) + normalizedExtension;
        }
        return safeLabel;
    }

    private String fileNameFromHref(String href) {
        try {
            URI uri = URI.create(href);
            String path = uri.getPath();
            if (path == null || path.isBlank()) {
                return "";
            }
            int slashIndex = path.lastIndexOf('/');
            String fileName = slashIndex >= 0 ? path.substring(slashIndex + 1) : path;
            return URLDecoder.decode(fileName, StandardCharsets.UTF_8);
        } catch (Exception exception) {
            return "";
        }
    }

    private String extensionOf(String fileName) {
        if (fileName == null) {
            return null;
        }
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex <= 0 || dotIndex == fileName.length() - 1) {
            return null;
        }
        return fileName.substring(dotIndex).toLowerCase(Locale.ROOT);
    }

    private String uniqueFileName(Path directory, String requestedFileName) {
        String safeName = SafePathUtil.sanitizeName(requestedFileName);
        if (!Files.exists(directory.resolve(safeName))) {
            return safeName;
        }
        String extension = extensionOf(safeName);
        String baseName = extension == null ? safeName : safeName.substring(0, safeName.length() - extension.length());
        String suffix = extension == null ? "" : extension;
        for (int index = 2; ; index++) {
            String candidate = baseName + "-" + String.format("%02d", index) + suffix;
            if (!Files.exists(directory.resolve(candidate))) {
                return candidate;
            }
        }
    }

    private String waitForDownloadUrl(String operatorId, String taskId) throws InterruptedException {
        long deadline = System.nanoTime() + pollTimeout.toNanos();
        while (System.nanoTime() < deadline) {
            DingtalkExportTaskResult result = dingtalkClient.queryExportTask(operatorId, taskId);
            if (result.isSuccess()) {
                return result.downloadUrl();
            }
            if (result.isFailed()) {
                log.warn("DingTalk export task failed, taskId={}, message={}", taskId, result.errorMessage());
                throw new BusinessException(ErrorCode.DINGTALK_EXPORT_FAILED, result.errorMessage());
            }
            Thread.sleep(pollInterval.toMillis());
        }
        log.warn("DingTalk export task polling timed out, taskId={}, timeoutSeconds={}",
                taskId, pollTimeout.toSeconds());
        throw new BusinessException(ErrorCode.DINGTALK_EXPORT_TIMEOUT, "DingTalk export task timed out: " + taskId);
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

    private record MarkdownReferenceLocalization(String markdown, List<String> warnings) {
    }
}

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
import com.example.dataplatform.dingtalk.policy.DingtalkDocumentScopePolicy;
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
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 执行单篇钉钉文档导出、下载、资源本地化和重试控制。
 */
@Slf4j
@Service
public class DingtalkDocumentExportWorker {
    private static final Pattern MARKDOWN_LINK = Pattern.compile("(?<!!)\\[([^]]+)]\\((\\S+)(?:\\s+\"[^\"]*\")?\\)");
    private static final Pattern DENTRY_UUID_QUERY = Pattern.compile("(?:^|[?&])(dentryUuid|dentryId|nodeId)=([^&#]+)");
    private static final Pattern DINGTALK_NODE_PATH = Pattern.compile("/i/nodes/([^/?#]+)");
    private static final Pattern EXPORT_FORMAT_HINT = Pattern.compile("can only be exported as ([a-zA-Z0-9]+)");
    private static final Set<String> DOWNLOADABLE_ATTACHMENT_EXTENSIONS = Set.of(
            ".pdf", ".doc", ".docx", ".xls", ".xlsx", ".csv", ".ppt", ".pptx",
            ".txt", ".rtf", ".zip", ".rar", ".7z", ".tar", ".gz", ".tgz", ".bz2",
            ".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".bmp", ".tif", ".tiff",
            ".mp3", ".wav", ".m4a", ".mp4", ".mov", ".avi", ".mkv");
    private static final Set<String> PHYSICAL_DENTRY_EXTENSIONS = Set.of(
            ".xlsx", ".xls", ".csv", ".pdf", ".ppt", ".pptx", ".zip", ".rar", ".7z");

    private final DingtalkClient dingtalkClient;
    private final LocalExportWriter writer;
    private final DocxImageExtractor imageExtractor;
    private final MarkdownImageLocalizer imageLocalizer;
    private final Duration pollInterval;
    private final Duration pollTimeout;
    private final int maxRetryCount;
    private final Duration retryInitialDelay;
    private final Duration retryMaxDelay;
    private final DingtalkDocumentScopePolicy scopePolicy = new DingtalkDocumentScopePolicy();

    /**
     * 创建 DingtalkDocumentExportWorker 实例并注入所需依赖。
     */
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

    /**
     * 创建 DingtalkDocumentExportWorker 实例并注入所需依赖。
     */
    public DingtalkDocumentExportWorker(DingtalkClient dingtalkClient,
                                               LocalExportWriter writer,
                                               DocxImageExtractor imageExtractor,
                                               MarkdownImageLocalizer imageLocalizer,
                                               Duration pollInterval,
                                               Duration pollTimeout) {
        this(dingtalkClient, writer, imageExtractor, imageLocalizer, pollInterval, pollTimeout,
                0, Duration.ZERO, Duration.ZERO);
    }

    /**
     * 创建 DingtalkDocumentExportWorker 实例并注入所需依赖。
     */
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

    
    /**
     * 导出单篇钉钉文档，并在失败时按策略重试。
     */
    public DingtalkExportDocument exportDocument(String operatorId, DingtalkExportDocument document, Path jobOutputRoot) {
        return exportDocument(operatorId, document, jobOutputRoot, new AtomicBoolean(false));
    }

    /**
     * 导出单篇文档，并在各外部副作用边界响应取消信号。
     */
    public DingtalkExportDocument exportDocument(String operatorId,
                                                  DingtalkExportDocument document,
                                                  Path jobOutputRoot,
                                                  AtomicBoolean cancelled) {
        var excludedExtension = scopePolicy.excludedExtension(document.getDocName());
        if (excludedExtension.isPresent()) {
            LocalDateTime now = LocalDateTime.now();
            document.setStatus(DingtalkExportDocumentStatus.EXCLUDED);
            document.setStartedAt(now);
            document.setFinishedAt(now);
            document.setMaxRetryCount(maxRetryCount);
            document.setRetryCount(0);
            document.setLocalPath(null);
            document.setErrorCode(null);
            document.setErrorMessage(null);
            log.info("Excluded unsupported DingTalk document from export, jobId={}, "
                            + "dentryUuid={}, docName={}, extension={}",
                    document.getJobId(), document.getDentryUuid(), document.getDocName(),
                    excludedExtension.get());
            return document;
        }
        document.setStatus(DingtalkExportDocumentStatus.RUNNING);
        document.setStartedAt(LocalDateTime.now());
        document.setMaxRetryCount(maxRetryCount);
        document.setRetryCount(document.getRetryCount() == null ? 0 : document.getRetryCount());
        log.debug("Started DingTalk document export, jobId={}, dentryUuid={}, docName={}, maxRetryCount={}",
                document.getJobId(), document.getDentryUuid(), document.getDocName(), maxRetryCount);
        for (int attempt = 0; attempt <= maxRetryCount; attempt++) {
            try {
                throwIfCancelled(cancelled);
                log.debug("Attempting DingTalk document export, jobId={}, dentryUuid={}, docName={}, attempt={}",
                        document.getJobId(), document.getDentryUuid(), document.getDocName(), attempt + 1);
                return exportDocumentAttempt(operatorId, document, jobOutputRoot, cancelled);
            } catch (Exception exception) {
                if (!cancelled.get() && !(exception instanceof CancellationException)
                        && attempt < maxRetryCount && isRetryable(exception)) {
                    document.setRetryCount(attempt + 1);
                    Duration delay = retryDelay(attempt);
                    log.warn("Retrying DingTalk document export, jobId={}, dentryUuid={}, docName={}, attempt={}, nextDelayMs={}, errorType={}, message={}",
                            document.getJobId(), document.getDentryUuid(), document.getDocName(), attempt + 1,
                            delay.toMillis(), exception.getClass().getSimpleName(), exception.getMessage());
                    sleepBeforeRetry(delay, cancelled);
                    continue;
                }
                document.setStatus(DingtalkExportDocumentStatus.FAILED);
                document.setErrorCode(exception instanceof BusinessException businessException
                        ? businessException.getErrorCode().name()
                        : ErrorCode.DINGTALK_EXPORT_FAILED.name());
                document.setErrorMessage(exception.getMessage() == null ? exception.toString() : exception.getMessage());
                document.setFinishedAt(LocalDateTime.now());
                deleteStagingDirectory(document, jobOutputRoot);
                document.setLocalPath(null);
                log.error("Failed DingTalk document export after retries, jobId={}, dentryUuid={}, docName={}, retryCount={}, errorCode={}, message={}",
                        document.getJobId(), document.getDentryUuid(), document.getDocName(), document.getRetryCount(),
                        document.getErrorCode(), document.getErrorMessage(), exception);
                return document;
            }
        }
        return document;
    }

    /**
     * 执行一次单篇文档导出尝试。
     */
    private DingtalkExportDocument exportDocumentAttempt(String operatorId,
                                                          DingtalkExportDocument document,
                                                          Path jobOutputRoot,
                                                          AtomicBoolean cancelled) throws Exception {
        throwIfCancelled(cancelled);
        Path documentDirectory = writer.prepareStagingDirectory(
                jobOutputRoot, document.getJobId(), document.getDentryUuid());
        throwIfCancelled(cancelled);
        var conversion = exportDocumentContent(
                operatorId,
                document.getDentryUuid(),
                document.getDocName(),
                documentDirectory,
                document::setDingtalkTaskId,
                new HashSet<>(Set.of(document.getDentryUuid())),
                cancelled
        );
        throwIfCancelled(cancelled);
        writer.writeDocument(documentDirectory, document.getDocName(), document.getDentryUuid(), conversion);
        document.setLocalPath(documentDirectory.toString());
        document.setStatus(DingtalkExportDocumentStatus.SUCCESS);
        document.setFinishedAt(LocalDateTime.now());
        log.debug("Finished DingTalk document export, jobId={}, dentryUuid={}, docName={}, localPath={}",
                document.getJobId(), document.getDentryUuid(), document.getDocName(), document.getLocalPath());
        return document;
    }

    /**
     * 判断异常是否适合按重试策略再次导出。
     */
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

    /**
     * 在下一次重试前等待指定时间。
     */
    private void sleepBeforeRetry(Duration delay, AtomicBoolean cancelled) {
        throwIfCancelled(cancelled);
        if (delay.isZero()) {
            return;
        }
        try {
            Thread.sleep(delay.toMillis());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new CancellationException("文档导出已取消");
        }
        throwIfCancelled(cancelled);
    }

    /**
     * 根据当前重试次数计算指数退避等待时间。
     */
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

    /**
     * 计算单篇文档的本地输出目录。
     */
    private Path resolveDocumentDirectory(DingtalkExportDocument document, Path jobOutputRoot) {
        return writer.resolveStagingDirectory(jobOutputRoot, document.getJobId(), document.getDentryUuid());
    }

    private void deleteStagingDirectory(DingtalkExportDocument document, Path jobOutputRoot) {
        try {
            writer.deleteDocumentDirectory(resolveDocumentDirectory(document, jobOutputRoot));
        } catch (BusinessException cleanupException) {
            log.warn("Failed to clean DingTalk document staging directory, jobId={}, dentryUuid={}, message={}",
                    document.getJobId(), document.getDentryUuid(), cleanupException.getMessage());
        }
    }

    /**
     * 导出文档正文、图片和引用文档，并组装 Markdown 结果。
     */
    private MarkdownConversionResult exportDocumentContent(String operatorId,
                                                           String dentryUuid,
                                                           String docName,
                                                           Path documentDirectory,
                                                           Consumer<String> taskIdConsumer,
                                                           Set<String> visitingDentryUuids,
                                                           AtomicBoolean cancelled) throws Exception {
        throwIfCancelled(cancelled);
        String directAttachmentFormat = directAttachmentFormat(docName);
        if (visitingDentryUuids.size() == 1 && directAttachmentFormat != null) {
            log.debug("Exporting DingTalk document as direct attachment, dentryUuid={}, docName={}, targetFormat={}",
                    dentryUuid, docName, directAttachmentFormat);
            return exportTopLevelAttachment(operatorId, documentDirectory, docName, dentryUuid,
                    directAttachmentFormat, taskIdConsumer,
                    "Document type was detected from file extension; downloaded attachment directly.", cancelled);
        }
        String markdown;
        try {
            markdown = exportMarkdown(operatorId, dentryUuid, taskIdConsumer, cancelled);
        } catch (Exception exception) {
            throwIfCancelled(cancelled);
            if (visitingDentryUuids.size() == 1) {
                MarkdownConversionResult attachmentResult = exportTopLevelAttachmentFromHint(
                        operatorId, documentDirectory, docName, dentryUuid, exception, taskIdConsumer, cancelled);
                if (attachmentResult != null) {
                    return attachmentResult;
                }
            }
            throw exception;
        }
        List<String> localImagePaths = exportDocxImages(
                operatorId, dentryUuid, documentDirectory, taskIdConsumer, cancelled);
        throwIfCancelled(cancelled);
        var localized = imageLocalizer.localize(markdown, localImagePaths);
        var references = localizeReferencedDocuments(
                operatorId, localized.markdown(), documentDirectory, visitingDentryUuids, cancelled);

        List<String> warnings = new ArrayList<>();
        warnings.addAll(localized.warnings());
        warnings.addAll(references.warnings());
        return new MarkdownConversionResult(references.markdown(), localized.imagesLinked(), warnings);
    }

    /**
     * 根据钉钉错误提示尝试切换为附件导出。
     */
    private MarkdownConversionResult exportTopLevelAttachmentFromHint(String operatorId,
                                                                      Path documentDirectory,
                                                                      String docName,
                                                                      String dentryUuid,
                                                                      Exception sourceException,
                                                                      Consumer<String> taskIdConsumer,
                                                                      AtomicBoolean cancelled) throws Exception {
        throwIfCancelled(cancelled);
        String targetFormat = extractExportFormatHint(sourceException.getMessage());
        if (targetFormat == null) {
            return null;
        }
        log.warn("Falling back to DingTalk top-level attachment export, dentryUuid={}, docName={}, targetFormat={}, sourceMessage={}",
                dentryUuid, docName, targetFormat, sourceException.getMessage());
        return exportTopLevelAttachment(operatorId, documentDirectory, docName, dentryUuid, targetFormat, taskIdConsumer,
                "Document is not exportable as Markdown; downloaded attachment instead.", cancelled);
    }

    /**
     * 将无法转换为 Markdown 的顶层文档导出为附件。
     */
    private MarkdownConversionResult exportTopLevelAttachment(String operatorId,
                                                              Path documentDirectory,
                                                              String docName,
                                                              String dentryUuid,
                                                              String targetFormat,
                                                              Consumer<String> taskIdConsumer,
                                                              String warning,
                                                              AtomicBoolean cancelled) throws Exception {
        String replacementHref = exportDingtalkTopLevelFile(
                operatorId, documentDirectory, docName, dentryUuid, targetFormat, taskIdConsumer, cancelled);
        return topLevelAttachmentResult(docName, replacementHref, warning);
    }

    /**
     * 生成顶层附件导出场景的 Markdown 结果。
     */
    private MarkdownConversionResult topLevelAttachmentResult(String docName, String replacementHref, String warning) {
        String fileName = replacementHref.substring(replacementHref.lastIndexOf('/') + 1);
        String markdown = "# " + docName + "\n\n[" + fileName + "](" + replacementHref + ")\n";
        List<String> warnings = List.of(warning);
        return new MarkdownConversionResult(markdown, 0, warnings);
    }

    /**
     * 调用钉钉导出接口获取 Markdown 内容。
     */
    private String exportMarkdown(String operatorId,
                                  String dentryUuid,
                                  Consumer<String> taskIdConsumer,
                                  AtomicBoolean cancelled) throws Exception {
        throwIfCancelled(cancelled);
        var submitResult = dingtalkClient.submitExport(operatorId, dentryUuid, "markdown");
        taskIdConsumer.accept(submitResult.taskId());
        throwIfCancelled(cancelled);
        String downloadUrl = submitResult.downloadUrl() != null
                ? submitResult.downloadUrl()
                : waitForDownloadUrl(operatorId, submitResult.taskId(), cancelled);
        throwIfCancelled(cancelled);
        Path tempMarkdown = Files.createTempFile("dingtalk-", ".md");
        dingtalkClient.downloadFile(downloadUrl, tempMarkdown);
        throwIfCancelled(cancelled);
        String markdown = Files.readString(tempMarkdown);
        if (markdown == null || markdown.isBlank()) {
            throw new BusinessException(ErrorCode.DINGTALK_DOWNLOAD_FAILED, "Downloaded Markdown is empty");
        }
        return markdown;
    }

    /**
     * 导出 DOCX 版本并提取其中的图片资源。
     */
    private List<String> exportDocxImages(String operatorId,
                                          String dentryUuid,
                                          Path documentDirectory,
                                          Consumer<String> taskIdConsumer,
                                          AtomicBoolean cancelled) throws Exception {
        throwIfCancelled(cancelled);
        var submitResult = dingtalkClient.submitExport(operatorId, dentryUuid, "docx");
        taskIdConsumer.accept(submitResult.taskId());
        throwIfCancelled(cancelled);
        String downloadUrl = submitResult.downloadUrl() != null
                ? submitResult.downloadUrl()
                : waitForDownloadUrl(operatorId, submitResult.taskId(), cancelled);
        throwIfCancelled(cancelled);
        Path tempDocx = Files.createTempFile("dingtalk-", ".docx");
        dingtalkClient.downloadFile(downloadUrl, tempDocx);
        throwIfCancelled(cancelled);
        return imageExtractor.extractImages(tempDocx, documentDirectory);
    }

    /**
     * 导出并本地化 Markdown 中引用的钉钉文档链接。
     */
    private MarkdownReferenceLocalization localizeReferencedDocuments(String operatorId,
                                                                      String markdown,
                                                                      Path documentDirectory,
                                                                      Set<String> visitingDentryUuids,
                                                                      AtomicBoolean cancelled) {
        Matcher matcher = MARKDOWN_LINK.matcher(markdown);
        StringBuilder rewritten = new StringBuilder();
        List<String> warnings = new ArrayList<>();
        while (matcher.find()) {
            throwIfCancelled(cancelled);
            String label = matcher.group(1);
            String href = matcher.group(2);
            String dentryUuid = extractDentryUuid(href);
            if ((dentryUuid == null || dentryUuid.isBlank()) && !isDownloadableAttachmentLink(label, href)) {
                continue;
            }

            String replacementHref = null;
            if (dentryUuid != null && !dentryUuid.isBlank() && !visitingDentryUuids.contains(dentryUuid)) {
                try {
                    if (isPhysicalDentryFile(label)) {
                        replacementHref = exportDingtalkAttachment(
                                operatorId, documentDirectory, label, dentryUuid,
                                directAttachmentFormat(label), taskId -> {
                                }, cancelled);
                    } else {
                        replacementHref = exportReferencedDocument(
                                operatorId, documentDirectory, visitingDentryUuids, label, dentryUuid, cancelled);
                    }
                } catch (Exception exception) {
                    throwIfCancelled(cancelled);
                    warnings.add("Referenced document export failed, trying attachment download: " + label + " (" + exception.getMessage() + ")");
                    log.warn("Referenced DingTalk document export failed, label={}, dentryUuid={}, message={}",
                            label, dentryUuid, exception.getMessage());
                    try {
                        replacementHref = exportDingtalkAttachmentFromHint(
                                operatorId, documentDirectory, label, dentryUuid, exception, cancelled);
                    } catch (Exception attachmentException) {
                        throwIfCancelled(cancelled);
                        warnings.add("DingTalk attachment export failed: " + label + " (" + attachmentException.getMessage() + ")");
                    }
                }
            }
            if (replacementHref == null && isDownloadableAttachmentLink(label, href)) {
                try {
                    replacementHref = downloadAttachment(documentDirectory, label, href, cancelled);
                } catch (Exception exception) {
                    throwIfCancelled(cancelled);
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

    /**
     * 导出 Markdown 中引用到的钉钉文档。
     */
    private String exportReferencedDocument(String operatorId,
                                            Path documentDirectory,
                                            Set<String> visitingDentryUuids,
                                            String label,
                                            String dentryUuid,
                                            AtomicBoolean cancelled) throws Exception {
        throwIfCancelled(cancelled);
        Path referenceDirectory = documentDirectory.resolve("references").resolve(SafePathUtil.sanitizeName(label));
        writer.prepareDocumentDirectory(referenceDirectory);
        throwIfCancelled(cancelled);
        visitingDentryUuids.add(dentryUuid);
        try {
            var referenced = exportDocumentContent(operatorId, dentryUuid, label, referenceDirectory, taskId -> {
            }, visitingDentryUuids, cancelled);
            throwIfCancelled(cancelled);
            writer.writeDocument(referenceDirectory, label, dentryUuid, referenced);
            return "references/" + SafePathUtil.sanitizeName(label) + "/README.md";
        } finally {
            visitingDentryUuids.remove(dentryUuid);
        }
    }

    /**
     * 下载 Markdown 链接中的外部附件到本地 attachments 目录。
     */
    private String downloadAttachment(Path documentDirectory,
                                      String label,
                                      String href,
                                      AtomicBoolean cancelled) throws Exception {
        throwIfCancelled(cancelled);
        Path attachmentsDirectory = documentDirectory.resolve("attachments");
        Files.createDirectories(attachmentsDirectory);
        String fileName = uniqueFileName(attachmentsDirectory, attachmentFileName(label, href));
        Path targetFile = attachmentsDirectory.resolve(fileName);
        throwIfCancelled(cancelled);
        dingtalkClient.downloadFile(href, targetFile);
        return "attachments/" + fileName;
    }

    /**
     * 根据钉钉错误提示导出引用文档附件，并忽略任务 ID 回写。
     */
    private String exportDingtalkAttachmentFromHint(String operatorId,
                                                    Path documentDirectory,
                                                    String label,
                                                    String dentryUuid,
                                                    Exception sourceException,
                                                    AtomicBoolean cancelled) throws Exception {
        return exportDingtalkAttachmentFromHint(operatorId, documentDirectory, label, dentryUuid, sourceException, taskId -> {
        }, cancelled);
    }

    /**
     * 根据钉钉错误提示导出引用文档附件。
     */
    private String exportDingtalkAttachmentFromHint(String operatorId,
                                                    Path documentDirectory,
                                                    String label,
                                                    String dentryUuid,
                                                    Exception sourceException,
                                                    Consumer<String> taskIdConsumer,
                                                    AtomicBoolean cancelled) throws Exception {
        throwIfCancelled(cancelled);
        String targetFormat = extractExportFormatHint(sourceException.getMessage());
        if (targetFormat == null) {
            return null;
        }
        return exportDingtalkAttachment(
                operatorId, documentDirectory, label, dentryUuid, targetFormat, taskIdConsumer, cancelled);
    }

    /**
     * 按指定格式导出钉钉引用文档并保存为本地附件。
     */
    private String exportDingtalkAttachment(String operatorId,
                                            Path documentDirectory,
                                            String label,
                                            String dentryUuid,
                                            String targetFormat,
                                            Consumer<String> taskIdConsumer,
                                            AtomicBoolean cancelled) throws Exception {
        throwIfCancelled(cancelled);
        Path attachmentsDirectory = documentDirectory.resolve("attachments");
        Files.createDirectories(attachmentsDirectory);
        String fileName = attachmentFileNameWithExtension(label, targetFormat);
        fileName = uniqueFileName(attachmentsDirectory, fileName);
        if (isPhysicalDentryFile(label)) {
            dingtalkClient.downloadDentryFile(operatorId, dentryUuid, attachmentsDirectory.resolve(fileName));
            return "attachments/" + fileName;
        }
        var submitResult = dingtalkClient.submitExport(operatorId, dentryUuid, targetFormat);
        taskIdConsumer.accept(submitResult.taskId());
        throwIfCancelled(cancelled);
        String downloadUrl = submitResult.downloadUrl() != null
                ? submitResult.downloadUrl()
                : waitForDownloadUrl(operatorId, submitResult.taskId(), cancelled);

        throwIfCancelled(cancelled);
        dingtalkClient.downloadFile(downloadUrl, attachmentsDirectory.resolve(fileName));
        return "attachments/" + fileName;
    }

    /**
     * 按指定格式导出顶层钉钉文件并放在文档目录根部。
     */
    private String exportDingtalkTopLevelFile(String operatorId,
                                              Path documentDirectory,
                                              String label,
                                              String dentryUuid,
                                              String targetFormat,
                                              Consumer<String> taskIdConsumer,
                                              AtomicBoolean cancelled) throws Exception {
        throwIfCancelled(cancelled);
        String fileName = attachmentFileNameWithExtension(label, targetFormat);
        if (isPhysicalDentryFile(label)) {
            dingtalkClient.downloadDentryFile(operatorId, dentryUuid, documentDirectory.resolve(fileName));
            return fileName;
        }
        var submitResult = dingtalkClient.submitExport(operatorId, dentryUuid, targetFormat);
        taskIdConsumer.accept(submitResult.taskId());
        throwIfCancelled(cancelled);
        String downloadUrl = submitResult.downloadUrl() != null
                ? submitResult.downloadUrl()
                : waitForDownloadUrl(operatorId, submitResult.taskId(), cancelled);

        throwIfCancelled(cancelled);
        dingtalkClient.downloadFile(downloadUrl, documentDirectory.resolve(fileName));
        return fileName;
    }

    /**
     * 根据文件扩展名判断是否可以直接按附件格式导出。
     */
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

    private boolean isPhysicalDentryFile(String fileName) {
        String extension = extensionOf(fileName);
        return extension != null && PHYSICAL_DENTRY_EXTENSIONS.contains(extension);
    }

    /**
     * 从钉钉链接的查询参数或节点路径中提取文档唯一 ID。
     */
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

    /**
     * 从钉钉错误消息中提取可用的导出格式提示。
     */
    private String extractExportFormatHint(String message) {
        if (message == null) {
            return null;
        }
        Matcher matcher = EXPORT_FORMAT_HINT.matcher(message);
        return matcher.find() ? matcher.group(1).toLowerCase(Locale.ROOT) : null;
    }

    /**
     * 判断 Markdown 链接是否指向可下载的附件资源。
     */
    private boolean isDownloadableAttachmentLink(String label, String href) {
        if (!isHttpLink(href)) {
            return false;
        }
        String fileName = attachmentFileName(label, href);
        String extension = extensionOf(fileName);
        return extension != null && DOWNLOADABLE_ATTACHMENT_EXTENSIONS.contains(extension);
    }

    /**
     * 判断链接是否为 HTTP 或 HTTPS 地址。
     */
    private boolean isHttpLink(String href) {
        String lower = href.toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    /**
     * 提取链接主机名用于日志记录，解析失败时返回占位值。
     */
    private String safeHost(String href) {
        try {
            URI uri = URI.create(href);
            return uri.getHost();
        } catch (Exception exception) {
            return "invalid-uri";
        }
    }

    /**
     * 从链接或文本标签中推断附件文件名。
     */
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

    /**
     * 确保附件文件名带有目标导出格式对应的扩展名。
     */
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

    /**
     * 从链接路径中解析并解码原始文件名。
     */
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

    /**
     * 提取规范化的小写文件扩展名。
     */
    private String extensionOf(String fileName) {
        if (fileName == null) {
            return null;
        }
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex <= 0 || dotIndex == fileName.length() - 1) {
            return null;
        }
        String extension = fileName.substring(dotIndex).toLowerCase(Locale.ROOT);
        return extension.matches("\\.[a-z0-9]{1,10}") ? extension : null;
    }

    /**
     * 在目标目录中生成不会覆盖已有文件的安全文件名。
     */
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

    /**
     * 等待钉钉导出任务产出下载地址。
     */
    private String waitForDownloadUrl(String operatorId,
                                      String taskId,
                                      AtomicBoolean cancelled) throws InterruptedException {
        long deadline = System.nanoTime() + pollTimeout.toNanos();
        while (System.nanoTime() < deadline) {
            throwIfCancelled(cancelled);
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

    private void throwIfCancelled(AtomicBoolean cancelled) {
        if (cancelled.get() || Thread.currentThread().isInterrupted()) {
            throw new CancellationException("文档导出已取消");
        }
    }

    /**
     * 解析文档来源路径 JSON，失败时返回空路径。
     */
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

    /**
     * Markdown 引用链接本地化后的内容和告警信息。
     */
    private record MarkdownReferenceLocalization(String markdown, List<String> warnings) {
    }
}

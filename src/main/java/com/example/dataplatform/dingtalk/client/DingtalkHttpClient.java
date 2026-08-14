package com.example.dataplatform.dingtalk.client;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.dingtalk.client.DingtalkClient;
import com.example.dataplatform.dingtalk.client.response.DingtalkExportSubmitResult;
import com.example.dataplatform.dingtalk.client.response.DingtalkExportTaskResult;
import com.example.dataplatform.dingtalk.client.response.DingtalkDentryLocation;
import com.example.dataplatform.dingtalk.client.response.DingtalkFileDownloadInfo;
import com.example.dataplatform.dingtalk.client.response.DingtalkNode;
import com.example.dataplatform.dingtalk.client.response.DingtalkNodePage;
import com.example.dataplatform.dingtalk.client.response.DingtalkWorkspace;
import com.example.dataplatform.dingtalk.security.SafeRemoteDownloadPolicy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.util.Timeout;
import org.springframework.stereotype.Component;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.io.InputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 基于 Spring RestClient 的钉钉开放 API 客户端实现。
 */
@Slf4j
@Component
public class DingtalkHttpClient implements DingtalkClient, InitializingBean, DisposableBean {
    private static final String API_BASE_URL = "https://api.dingtalk.com";
    private static final Set<String> FORBIDDEN_DOWNLOAD_HEADERS = Set.of(
            "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "te", "trailer", "transfer-encoding", "upgrade", "host", "content-length");
    private final DingtalkExportProperties properties;
    private final RestClient restClient;
    private final SafeRemoteDownloadPolicy downloadPolicy;
    private final CloseableHttpClient downloadHttpClient;
    private String cachedAccessToken;
    private Instant tokenExpiresAt = Instant.EPOCH;

    /**
     * 创建 DingtalkHttpClient 实例并注入所需依赖。
     */
    @Autowired
    public DingtalkHttpClient(DingtalkExportProperties properties, SafeRemoteDownloadPolicy downloadPolicy) {
        this(properties, downloadPolicy, createDownloadHttpClient(properties, downloadPolicy));
    }

    DingtalkHttpClient(DingtalkExportProperties properties,
                       SafeRemoteDownloadPolicy downloadPolicy,
                       CloseableHttpClient downloadHttpClient) {
        this(properties, downloadPolicy, downloadHttpClient, API_BASE_URL);
    }

    DingtalkHttpClient(DingtalkExportProperties properties,
                       SafeRemoteDownloadPolicy downloadPolicy,
                       CloseableHttpClient downloadHttpClient,
                       String apiBaseUrl) {
        this.properties = properties;
        this.downloadPolicy = downloadPolicy;
        this.downloadHttpClient = downloadHttpClient;
        var requestFactory = requestFactory(properties);
        this.restClient = RestClient.builder()
                .baseUrl(apiBaseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    /**
     * 分页查询当前操作者可访问的钉钉知识库空间。
     */
    @Override
    public DingtalkNodePage<DingtalkWorkspace> listWorkspaces(String operatorId, String nextToken) {
        ensureConfigured();
        String uri = "/v2.0/wiki/workspaces?operatorId=" + operatorId + "&maxResults=30&withPermissionRole=true"
                + (nextToken == null || nextToken.isBlank() ? "" : "&nextToken=" + nextToken);
        Map<String, Object> response = get(uri);
        List<Map<String, Object>> rawItems = readList(response, "workspaces", "items", "data");
        List<DingtalkWorkspace> workspaces = new ArrayList<>();
        for (Map<String, Object> item : rawItems) {
            workspaces.add(new DingtalkWorkspace(
                    readString(item, "workspaceId", "id"),
                    readString(item, "name"),
                    readString(item, "rootNodeId")
            ));
        }
        return new DingtalkNodePage<>(workspaces, readString(response, "nextToken"));
    }

    /**
     * 分页查询指定父节点下的钉钉知识库节点。
     */
    @Override
    public DingtalkNodePage<DingtalkNode> listNodes(String operatorId, String parentNodeId, String nextToken) {
        ensureConfigured();
        String uri = "/v2.0/wiki/nodes?operatorId=" + operatorId + "&parentNodeId=" + parentNodeId
                + "&maxResults=50&withPermissionRole=true"
                + (nextToken == null || nextToken.isBlank() ? "" : "&nextToken=" + nextToken);
        Map<String, Object> response = get(uri);
        List<Map<String, Object>> rawItems = readList(response, "nodes", "items", "data");
        List<DingtalkNode> nodes = new ArrayList<>();
        for (Map<String, Object> item : rawItems) {
            nodes.add(new DingtalkNode(
                    readString(item, "nodeId", "dentryUuid", "id"),
                    readString(item, "name"),
                    readString(item, "type"),
                    readDateTime(item, "updatedAt", "modifiedTime", "gmtModified", "updateTime"),
                    readString(item, "version", "revision", "docVersion")
            ));
        }
        return new DingtalkNodePage<>(nodes, readString(response, "nextToken"));
    }

    /**
     * 提交钉钉 DOCX 格式导出任务。
     */
    @Override
    public DingtalkExportSubmitResult submitDocxExport(String operatorId, String dentryUuid) {
        return submitExport(operatorId, dentryUuid, "docx");
    }

    /**
     * 提交指定格式的钉钉文档导出任务。
     */
    @Override
    public DingtalkExportSubmitResult submitExport(String operatorId, String dentryUuid, String targetFormat) {
        ensureConfigured();
        Map<String, Object> response = post("/v2.0/doc/me/export/submit", Map.of(
                "operatorId", operatorId,
                "dentryUuid", dentryUuid,
                "targetFormat", targetFormat
        ));
        return new DingtalkExportSubmitResult(readString(response, "taskId"), readString(response, "downloadUrl"));
    }

    /**
     * 查询钉钉异步导出任务状态。
     */
    @Override
    public DingtalkExportTaskResult queryExportTask(String operatorId, String taskId) {
        ensureConfigured();
        String uri = "/v2.0/doc/me/export/task/query?operatorId=" + operatorId + "&taskId=" + taskId;
        Map<String, Object> response = get(uri);
        return new DingtalkExportTaskResult(
                readString(response, "status"),
                readString(response, "downloadUrl"),
                readString(response, "errorMessage", "message")
        );
    }

    /**
     * 下载钉钉导出的文件到本地目标路径。
     */
    @Override
    public void downloadFile(String downloadUrl, Path targetFile) {
        downloadFile(downloadUrl, Map.of(), targetFile);
    }

    /**
     * 查询知识库物理文件的存储位置和签名下载信息后，将原文件下载到本地。
     */
    @Override
    public void downloadDentryFile(String operatorId, String dentryUuid, Path targetFile) {
        ensureConfigured();
        try {
            DingtalkDentryLocation location = queryDentryLocation(operatorId, dentryUuid);
            DingtalkFileDownloadInfo downloadInfo = queryFileDownloadInfo(operatorId, location);
            downloadFile(downloadInfo.downloadUrl(), downloadInfo.headers(), targetFile);
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            log.error("Failed to obtain DingTalk physical file download information, dentryUuid={}, "
                            + "errorType={}, message={}",
                    dentryUuid, exception.getClass().getSimpleName(), safeErrorMessage(exception));
            throw downloadFailed("获取钉钉物理文件下载信息失败");
        }
    }

    private DingtalkDentryLocation queryDentryLocation(String operatorId, String dentryUuid) {
        String uri = UriComponentsBuilder
                .fromPath("/v2.0/doc/dentries/{dentryUuid}/queryDentryId")
                .queryParam("operatorId", operatorId)
                .buildAndExpand(dentryUuid)
                .encode()
                .toUriString();
        Map<String, Object> response = get(uri);
        String resolvedUuid = requireResponseString(response, "dentryUuid");
        String dentryId = requireResponseString(response, "dentryId");
        String spaceId = requireResponseString(response, "spaceId");
        return new DingtalkDentryLocation(resolvedUuid, dentryId, spaceId);
    }

    private DingtalkFileDownloadInfo queryFileDownloadInfo(String operatorId,
                                                            DingtalkDentryLocation location) {
        String uri = UriComponentsBuilder
                .fromPath("/v1.0/storage/spaces/{spaceId}/dentries/{dentryId}/downloadInfos/query")
                .queryParam("unionId", operatorId)
                .buildAndExpand(location.spaceId(), location.dentryId())
                .encode()
                .toUriString();
        Map<String, Object> response = post(uri, Map.of(
                "option", Map.of("version", 1, "preferIntranet", false)
        ));
        String protocol = requireResponseString(response, "protocol");
        if (!"HEADER_SIGNATURE".equals(protocol)) {
            throw downloadFailed("钉钉物理文件下载协议不受支持");
        }
        Map<String, Object> signatureInfo = requireResponseMap(response, "headerSignatureInfo");
        String downloadUrl = firstRequiredString(signatureInfo, "resourceUrls");
        Map<String, String> headers = requireDownloadHeaders(signatureInfo, "headers");
        return new DingtalkFileDownloadInfo(protocol, downloadUrl, headers);
    }

    private void downloadFile(String downloadUrl, Map<String, String> headers, Path targetFile) {
        Path partFile = targetFile.resolveSibling(targetFile.getFileName() + ".part");
        try {
            log.debug("Downloading DingTalk export file, host={}, targetFile={}",
                    safeDownloadHost(downloadUrl), targetFile);
            Files.createDirectories(targetFile.toAbsolutePath().getParent());
            Files.deleteIfExists(partFile);
            long bytes = downloadToPartFile(URI.create(downloadUrl), headers, partFile);
            moveCompletedDownload(partFile, targetFile);
            log.debug("Downloaded DingTalk export file, host={}, targetFile={}, bytes={}",
                    safeDownloadHost(downloadUrl), targetFile, bytes);
        } catch (BusinessException exception) {
            deletePartFile(partFile);
            log.warn("Rejected DingTalk export download, host={}, targetFile={}, message={}",
                    safeDownloadHost(downloadUrl), targetFile, safeErrorMessage(exception));
            throw exception;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            deletePartFile(partFile);
            throw new BusinessException(ErrorCode.DINGTALK_DOWNLOAD_FAILED, "下载被中断");
        } catch (Exception exception) {
            deletePartFile(partFile);
            log.error("Failed to download DingTalk export file, host={}, targetFile={}, errorType={}, message={}",
                    safeDownloadHost(downloadUrl), targetFile, exception.getClass().getSimpleName(), safeErrorMessage(exception));
            throw new BusinessException(ErrorCode.DINGTALK_DOWNLOAD_FAILED, "Failed to download DingTalk export file: " + exception.getMessage());
        }
    }

    private long downloadToPartFile(URI initialUri, Map<String, String> headers, Path partFile) throws Exception {
        URI currentUri = initialUri;
        for (int redirects = 0; ; redirects++) {
            URI validatedUri = downloadPolicy.validate(currentUri);
            DownloadAttempt attempt = executeDownloadRequest(validatedUri, headers, partFile);
            if (!attempt.redirect()) {
                return attempt.bytes();
            }
            if (redirects >= 5) {
                throw downloadFailed("下载地址重定向超过 5 次");
            }
            URI redirectUri = validatedUri.resolve(attempt.location());
            if (!headers.isEmpty() && !sameOrigin(validatedUri, redirectUri)) {
                throw downloadFailed("带签名请求头的下载不允许跨主机重定向");
            }
            currentUri = redirectUri;
        }
    }

    @SuppressWarnings("deprecation")
    private DownloadAttempt executeDownloadRequest(URI uri,
                                                   Map<String, String> headers,
                                                   Path partFile) throws IOException {
        HttpGet request = new HttpGet(uri);
        headers.forEach(request::setHeader);
        CloseableHttpResponse response = downloadHttpClient.execute(request);
        try {
            int status = response.getCode();
            if (isRedirect(status)) {
                var location = response.getFirstHeader("Location");
                if (location == null || location.getValue().isBlank()) {
                    throw downloadFailed("重定向响应缺少 Location");
                }
                response.close(CloseMode.IMMEDIATE);
                return DownloadAttempt.redirect(location.getValue());
            }
            if (status < 200 || status >= 300) {
                throw downloadFailed("下载响应状态异常: " + status);
            }
            long bytes = writeLimited(response.getEntity(), partFile);
            response.close();
            return DownloadAttempt.completed(bytes);
        } catch (IOException | RuntimeException exception) {
            response.close(CloseMode.IMMEDIATE);
            throw exception;
        }
    }

    private long writeLimited(HttpEntity entity, Path partFile) throws IOException {
        long limit = Math.max(1, properties.getMaxAttachmentSizeBytes());
        long contentLength = entity == null ? 0 : entity.getContentLength();
        if (contentLength > limit) {
            throw downloadFailed("下载文件超过大小限制");
        }

        long total = 0;
        byte[] buffer = new byte[8192];
        InputStream input = entity == null ? InputStream.nullInputStream() : entity.getContent();
        try (var output = Files.newOutputStream(partFile)) {
            for (int read; (read = input.read(buffer)) != -1; ) {
                total += read;
                if (total > limit) {
                    throw downloadFailed("下载文件超过大小限制");
                }
                output.write(buffer, 0, read);
            }
        }
        return total;
    }

    private boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private boolean sameOrigin(URI first, URI second) {
        return first.getScheme().equalsIgnoreCase(second.getScheme())
                && first.getHost().equalsIgnoreCase(second.getHost())
                && effectivePort(first) == effectivePort(second);
    }

    private int effectivePort(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private BusinessException downloadFailed(String message) {
        return new BusinessException(ErrorCode.DINGTALK_DOWNLOAD_FAILED, message);
    }

    private void moveCompletedDownload(Path partFile, Path targetFile) throws Exception {
        try {
            Files.move(partFile, targetFile,
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(partFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void deletePartFile(Path partFile) {
        try {
            Files.deleteIfExists(partFile);
        } catch (Exception exception) {
            log.warn("Failed to delete partial DingTalk download, targetFile={}, message={}",
                    partFile, exception.getMessage());
        }
    }

    private static CloseableHttpClient createDownloadHttpClient(DingtalkExportProperties properties,
                                                                 SafeRemoteDownloadPolicy policy) {
        Timeout connectTimeout = Timeout.ofSeconds(Math.max(1, properties.getHttpConnectTimeoutSeconds()));
        Timeout readTimeout = Timeout.ofSeconds(Math.max(1, properties.getHttpReadTimeoutSeconds()));
        DnsResolver resolver = new DnsResolver() {
            @Override
            public InetAddress[] resolve(String host) throws UnknownHostException {
                return policy.resolveValidatedAddresses(host);
            }

            @Override
            public String resolveCanonicalHostname(String host) {
                return host;
            }
        };
        var connectionManager = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(resolver)
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(connectTimeout)
                        .setSocketTimeout(readTimeout)
                        .build())
                .build();
        return HttpClients.custom()
                .setConnectionManager(connectionManager)
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setResponseTimeout(readTimeout)
                        .build())
                .disableRedirectHandling()
                .build();
    }

    @Override
    public void afterPropertiesSet() {
        ensureConfigured();
        if (properties.getMaxAttachmentSizeBytes() <= 0) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "附件大小上限必须大于 0");
        }
    }

    @Override
    public void destroy() throws Exception {
        downloadHttpClient.close();
    }

    private record DownloadAttempt(boolean redirect, String location, long bytes) {
        private static DownloadAttempt redirect(String location) {
            return new DownloadAttempt(true, location, 0);
        }

        private static DownloadAttempt completed(long bytes) {
            return new DownloadAttempt(false, null, bytes);
        }
    }

    /**
     * 创建带连接和读取超时的 HTTP 请求工厂。
     */
    private JdkClientHttpRequestFactory requestFactory(DingtalkExportProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.max(1, properties.getHttpConnectTimeoutSeconds())))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(Math.max(1, properties.getHttpReadTimeoutSeconds())));
        return requestFactory;
    }

    /**
     * 校验钉钉应用凭证是否已经完成配置。
     */
    private void ensureConfigured() {
        if (properties.getAppKey() == null || properties.getAppKey().isBlank()
                || properties.getAppSecret() == null || properties.getAppSecret().isBlank()) {
            throw new BusinessException(ErrorCode.DINGTALK_AUTH_FAILED, "DingTalk app key and secret must be configured");
        }
    }

    /**
     * 获取可用的钉钉访问令牌，优先复用未过期的缓存令牌。
     */
    private String accessToken() {
        if (cachedAccessToken != null && Instant.now().isBefore(tokenExpiresAt.minusSeconds(60))) {
            log.debug("Using cached DingTalk access token, expiresAt={}", tokenExpiresAt);
            return cachedAccessToken;
        }
        Map<String, Object> response = restClient.post()
                .uri("/v1.0/oauth2/accessToken")
                .body(Map.of("appKey", properties.getAppKey(), "appSecret", properties.getAppSecret()))
                .retrieve()
                .body(Map.class);
        cachedAccessToken = readString(response, "accessToken");
        Object expireIn = response == null ? null : response.get("expireIn");
        long seconds = expireIn instanceof Number number ? number.longValue() : 7200L;
        tokenExpiresAt = Instant.now().plusSeconds(seconds);
        log.debug("Refreshed DingTalk access token, expiresAt={}", tokenExpiresAt);
        return cachedAccessToken;
    }

    /**
     * 查询任务状态或调用 GET API。
     */
    private Map<String, Object> get(String uri) {
        String api = safeApiName(uri);
        try {
            log.debug("Calling DingTalk API, method=GET, api={}", api);
            Map<String, Object> response = restClient.get()
                    .uri(uri)
                    .header("x-acs-dingtalk-access-token", accessToken())
                    .retrieve()
                    .body(Map.class);
            log.debug("DingTalk API call completed, method=GET, api={}, hasResponse={}", api, response != null);
            return response;
        } catch (Exception exception) {
            log.error("DingTalk API call failed, method=GET, api={}, errorType={}, message={}",
                    api, exception.getClass().getSimpleName(), safeErrorMessage(exception));
            throw exception;
        }
    }

    /**
     * 调用钉钉 POST API 并记录安全日志。
     */
    private Map<String, Object> post(String uri, Map<String, Object> body) {
        String api = safeApiName(uri);
        try {
            log.debug("Calling DingTalk API, method=POST, api={}", api);
            Map<String, Object> response = restClient.post()
                    .uri(uri)
                    .header("x-acs-dingtalk-access-token", accessToken())
                    .body(body)
                    .retrieve()
                    .body(Map.class);
            log.debug("DingTalk API call completed, method=POST, api={}, hasResponse={}", api, response != null);
            return response;
        } catch (Exception exception) {
            log.error("DingTalk API call failed, method=POST, api={}, errorType={}, message={}",
                    api, exception.getClass().getSimpleName(), safeErrorMessage(exception));
            throw exception;
        }
    }

    String safeApiName(String uri) {
        if (uri == null || uri.isBlank()) {
            return "unknown";
        }
        int queryIndex = uri.indexOf('?');
        return queryIndex >= 0 ? uri.substring(0, queryIndex) : uri;
    }

    String safeDownloadHost(String downloadUrl) {
        try {
            return URI.create(downloadUrl).getHost();
        } catch (Exception exception) {
            return "invalid-url";
        }
    }

    String safeErrorMessage(Exception exception) {
        if (exception == null || exception.getMessage() == null) {
            return null;
        }
        return exception.getMessage()
                .replaceAll("https?://[^\\s\"']+", "<redacted-url>");
    }

    /**
     * 从响应对象中读取列表字段。
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> readList(Map<String, Object> source, String... keys) {
        if (source == null) {
            return List.of();
        }
        for (String key : keys) {
            Object value = source.get(key);
            if (value instanceof List<?> list) {
                return (List<Map<String, Object>>) list;
            }
        }
        return List.of();
    }

    /**
     * 按候选字段名从响应对象中读取字符串。
     */
    private String readString(Map<String, Object> source, String... keys) {
        if (source == null) {
            return null;
        }
        for (String key : keys) {
            Object value = source.get(key);
            if (value != null) {
                return value.toString();
            }
        }
        return null;
    }

    private String requireResponseString(Map<String, Object> source, String key) {
        Object value = source == null ? null : source.get(key);
        if (!(value instanceof String text) || text.isBlank()) {
            throw downloadFailed("钉钉物理文件下载响应缺少字段: " + key);
        }
        return text;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> requireResponseMap(Map<String, Object> source, String key) {
        Object value = source == null ? null : source.get(key);
        if (!(value instanceof Map<?, ?> rawMap)) {
            throw downloadFailed("钉钉物理文件下载响应缺少对象: " + key);
        }
        return (Map<String, Object>) rawMap;
    }

    private String firstRequiredString(Map<String, Object> source, String key) {
        Object value = source.get(key);
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            throw downloadFailed("钉钉物理文件下载响应缺少公共下载地址");
        }
        for (Object item : list) {
            if (!(item instanceof String text)) {
                throw downloadFailed("钉钉物理文件公共下载地址格式错误");
            }
            if (!text.isBlank()) {
                return text;
            }
        }
        throw downloadFailed("钉钉物理文件下载响应缺少公共下载地址");
    }

    private Map<String, String> requireDownloadHeaders(Map<String, Object> source, String key) {
        Object value = source.get(key);
        if (!(value instanceof Map<?, ?> rawHeaders)) {
            throw downloadFailed("钉钉物理文件下载响应缺少签名请求头");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : rawHeaders.entrySet()) {
            if (!(entry.getKey() instanceof String name) || !(entry.getValue() instanceof String headerValue)
                    || !isValidHeaderName(name) || containsControlCharacter(headerValue)
                    || FORBIDDEN_DOWNLOAD_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                throw downloadFailed("钉钉物理文件签名请求头格式错误");
            }
            headers.put(name, headerValue);
        }
        return Map.copyOf(headers);
    }

    private boolean isValidHeaderName(String name) {
        return !name.isBlank() && name.matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+");
    }

    private boolean containsControlCharacter(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character <= 31 || character == 127) {
                return true;
            }
        }
        return false;
    }

    /**
     * 从响应字段中解析本地日期时间。
     */
    private LocalDateTime readDateTime(Map<String, Object> source, String... keys) {
        String value = readString(source, keys);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            if (value.matches("\\d+")) {
                long epoch = Long.parseLong(value);
                if (value.length() <= 10) {
                    epoch *= 1000;
                }
                return LocalDateTime.ofInstant(Instant.ofEpochMilli(epoch), java.time.ZoneId.systemDefault());
            }
            return OffsetDateTime.parse(value).toLocalDateTime();
        } catch (Exception ignored) {
            try {
                return LocalDateTime.parse(value, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            } catch (Exception exception) {
                return null;
            }
        }
    }
}

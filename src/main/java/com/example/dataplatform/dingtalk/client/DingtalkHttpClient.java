package com.example.dataplatform.dingtalk.client;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.dingtalk.client.DingtalkClient;
import com.example.dataplatform.dingtalk.client.response.DingtalkExportSubmitResult;
import com.example.dataplatform.dingtalk.client.response.DingtalkExportTaskResult;
import com.example.dataplatform.dingtalk.client.response.DingtalkNode;
import com.example.dataplatform.dingtalk.client.response.DingtalkNodePage;
import com.example.dataplatform.dingtalk.client.response.DingtalkWorkspace;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 基于 Spring RestClient 的钉钉开放 API 客户端实现。
 */
@Slf4j
@Component
public class DingtalkHttpClient implements DingtalkClient {
    private final DingtalkExportProperties properties;
    private final RestClient restClient;
    private final RestClient downloadRestClient;
    private String cachedAccessToken;
    private Instant tokenExpiresAt = Instant.EPOCH;

    /**
     * 创建 DingtalkHttpClient 实例并注入所需依赖。
     */
    public DingtalkHttpClient(DingtalkExportProperties properties) {
        this.properties = properties;
        var requestFactory = requestFactory(properties);
        this.restClient = RestClient.builder()
                .baseUrl("https://api.dingtalk.com")
                .requestFactory(requestFactory)
                .build();
        this.downloadRestClient = RestClient.builder()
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
        try {
            log.debug("Downloading DingTalk export file, host={}, targetFile={}",
                    safeDownloadHost(downloadUrl), targetFile);
            byte[] bytes = downloadRestClient
                    .get()
                    .uri(URI.create(downloadUrl))
                    .retrieve()
                    .body(byte[].class);
            Files.createDirectories(targetFile.getParent());
            Files.write(targetFile, bytes == null ? new byte[0] : bytes);
            log.debug("Downloaded DingTalk export file, host={}, targetFile={}, bytes={}",
                    safeDownloadHost(downloadUrl), targetFile, bytes == null ? 0 : bytes.length);
        } catch (Exception exception) {
            log.error("Failed to download DingTalk export file, host={}, targetFile={}, errorType={}, message={}",
                    safeDownloadHost(downloadUrl), targetFile, exception.getClass().getSimpleName(), safeErrorMessage(exception));
            throw new BusinessException(ErrorCode.DINGTALK_DOWNLOAD_FAILED, "Failed to download DingTalk export file: " + exception.getMessage());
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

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

@Component
public class DingtalkHttpClient implements DingtalkClient {
    private final DingtalkExportProperties properties;
    private final RestClient restClient;
    private final RestClient downloadRestClient;
    private String cachedAccessToken;
    private Instant tokenExpiresAt = Instant.EPOCH;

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

    @Override
    public DingtalkExportSubmitResult submitDocxExport(String operatorId, String dentryUuid) {
        return submitExport(operatorId, dentryUuid, "docx");
    }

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

    @Override
    public void downloadFile(String downloadUrl, Path targetFile) {
        try {
            byte[] bytes = downloadRestClient
                    .get()
                    .uri(URI.create(downloadUrl))
                    .retrieve()
                    .body(byte[].class);
            Files.createDirectories(targetFile.getParent());
            Files.write(targetFile, bytes == null ? new byte[0] : bytes);
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.DINGTALK_DOWNLOAD_FAILED, "Failed to download DingTalk export file: " + exception.getMessage());
        }
    }

    private JdkClientHttpRequestFactory requestFactory(DingtalkExportProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.max(1, properties.getHttpConnectTimeoutSeconds())))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(Math.max(1, properties.getHttpReadTimeoutSeconds())));
        return requestFactory;
    }

    private void ensureConfigured() {
        if (properties.getAppKey() == null || properties.getAppKey().isBlank()
                || properties.getAppSecret() == null || properties.getAppSecret().isBlank()) {
            throw new BusinessException(ErrorCode.DINGTALK_AUTH_FAILED, "DingTalk app key and secret must be configured");
        }
    }

    private String accessToken() {
        if (cachedAccessToken != null && Instant.now().isBefore(tokenExpiresAt.minusSeconds(60))) {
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
        return cachedAccessToken;
    }

    private Map<String, Object> get(String uri) {
        return restClient.get()
                .uri(uri)
                .header("x-acs-dingtalk-access-token", accessToken())
                .retrieve()
                .body(Map.class);
    }

    private Map<String, Object> post(String uri, Map<String, Object> body) {
        return restClient.post()
                .uri(uri)
                .header("x-acs-dingtalk-access-token", accessToken())
                .body(body)
                .retrieve()
                .body(Map.class);
    }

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

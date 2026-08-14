package com.example.dataplatform.dingtalk.client;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.dingtalk.security.SafeRemoteDownloadPolicy;
import com.sun.net.httpserver.HttpServer;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DingtalkHttpClientTests {
    @TempDir
    Path tempDir;

    @Test
    void startupValidationRejectsMissingCredentials() {
        DingtalkExportProperties properties = new DingtalkExportProperties();

        assertThatThrownBy(() -> client(properties).afterPropertiesSet())
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(ErrorCode.DINGTALK_AUTH_FAILED));
    }

    @Test
    void startupValidationAcceptsConfiguredCredentials() {
        assertThatCode(() -> client(properties()).afterPropertiesSet()).doesNotThrowAnyException();
    }

    @Test
    void startupValidationRejectsNonPositiveAttachmentLimit() {
        DingtalkExportProperties properties = properties();
        properties.setMaxAttachmentSizeBytes(0);

        assertThatThrownBy(() -> client(properties).afterPropertiesSet())
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(ErrorCode.PARAM_ERROR));
    }

    @Test
    void downloadFileFailsWhenRemoteServerStopsSendingData() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(10_000);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.setExecutor(Executors.newSingleThreadExecutor());
        server.start();
        try {
            DingtalkHttpClient client = client(properties());

            String url = "http://localhost:" + server.getAddress().getPort() + "/slow";
            Path targetFile = Path.of(System.getProperty("java.io.tmpdir"), "dingtalk-slow-download.bin");

            assertTimeoutPreemptively(Duration.ofSeconds(3), () ->
                    assertThatThrownBy(() -> client.downloadFile(url, targetFile))
                            .isInstanceOf(BusinessException.class)
                            .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                                    .isEqualTo(ErrorCode.DINGTALK_DOWNLOAD_FAILED))
            );
        } finally {
            server.stop(0);
        }
    }

    @Test
    void downloadFileFailsWhenRemoteServerStopsMidStream() throws Exception {
        CountDownLatch releaseServer = new CountDownLatch(1);
        HttpServer server = startServer("/stalled-stream", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(1);
            exchange.getResponseBody().flush();
            try {
                releaseServer.await(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        try {
            Path target = tempDir.resolve("stalled.bin");

            assertTimeoutPreemptively(Duration.ofSeconds(3), () ->
                    assertDownloadRejected(client(properties()), server, "/stalled-stream", target));
            assertThat(target).doesNotExist();
            assertThat(tempDir.resolve("stalled.bin.part")).doesNotExist();
        } finally {
            releaseServer.countDown();
            server.stop(0);
        }
    }

    @Test
    void productionDownloadClientUsesPolicyResolverForActualConnection() throws Exception {
        SafeRemoteDownloadPolicy policy = mock(SafeRemoteDownloadPolicy.class);
        URI uri = URI.create("https://localhost:1/file.bin");
        when(policy.validate(any())).thenReturn(uri);
        when(policy.resolveValidatedAddresses("localhost"))
                .thenReturn(new java.net.InetAddress[]{java.net.InetAddress.getLoopbackAddress()});
        DingtalkHttpClient client = new DingtalkHttpClient(properties(), policy);

        assertThatThrownBy(() -> client.downloadFile(uri.toString(), tempDir.resolve("dns.bin")))
                .isInstanceOf(BusinessException.class);
        verify(policy).resolveValidatedAddresses("localhost");
    }

    @Test
    void downloadFileRejectsContentLengthOverConfiguredLimit() throws Exception {
        HttpServer server = startServer("/large-header", exchange -> {
            exchange.sendResponseHeaders(200, 20);
            exchange.getResponseBody().write(new byte[20]);
            exchange.close();
        });
        try {
            DingtalkExportProperties properties = properties();
            properties.setMaxAttachmentSizeBytes(4);
            Path target = tempDir.resolve("large.bin");

            assertDownloadRejected(client(properties), server, "/large-header", target);
            assertThat(target).doesNotExist();
            assertThat(tempDir.resolve("large.bin.part")).doesNotExist();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void downloadFileRejectsStreamThatExceedsConfiguredLimit() throws Exception {
        HttpServer server = startServer("/large-stream", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(new byte[]{1, 2, 3, 4, 5, 6});
            exchange.close();
        });
        try {
            DingtalkExportProperties properties = properties();
            properties.setMaxAttachmentSizeBytes(4);
            Path target = tempDir.resolve("stream.bin");

            assertDownloadRejected(client(properties), server, "/large-stream", target);
            assertThat(target).doesNotExist();
            assertThat(tempDir.resolve("stream.bin.part")).doesNotExist();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void downloadFileStopsImmediatelyWhenStreamExceedsConfiguredLimit() throws Exception {
        CountDownLatch releaseServer = new CountDownLatch(1);
        HttpServer server = startServer("/never-ending-large-stream", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(new byte[]{1, 2, 3, 4, 5, 6});
            exchange.getResponseBody().flush();
            try {
                releaseServer.await(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        try {
            DingtalkExportProperties properties = properties();
            properties.setMaxAttachmentSizeBytes(4);
            Path target = tempDir.resolve("never-ending.bin");
            DingtalkHttpClient client = client(properties);

            assertTimeoutPreemptively(Duration.ofMillis(700), () ->
                    assertDownloadRejected(client, server, "/never-ending-large-stream", target));
            assertThat(target).doesNotExist();
            assertThat(tempDir.resolve("never-ending.bin.part")).doesNotExist();
        } finally {
            releaseServer.countDown();
            server.stop(0);
        }
    }

    @Test
    void downloadFileValidatesEveryRedirectHop() throws Exception {
        HttpServer server = startServer("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", "/blocked");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        try {
            SafeRemoteDownloadPolicy policy = mock(SafeRemoteDownloadPolicy.class);
            when(policy.validate(any())).thenAnswer(invocation -> {
                URI uri = invocation.getArgument(0);
                if ("/blocked".equals(uri.getPath())) {
                    throw new BusinessException(ErrorCode.DINGTALK_DOWNLOAD_FAILED, "redirect host rejected");
                }
                return uri;
            });
            DingtalkHttpClient client = new DingtalkHttpClient(properties(), policy, downloadHttpClient());
            Path target = tempDir.resolve("redirect.bin");

            assertDownloadRejected(client, server, "/redirect", target);
            assertThat(target).doesNotExist();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void downloadDentryFileQueriesStorageLocationAndForwardsSignatureHeaders() throws Exception {
        AtomicReference<String> locationQuery = new AtomicReference<>();
        AtomicReference<String> downloadInfoQuery = new AtomicReference<>();
        AtomicReference<String> downloadInfoBody = new AtomicReference<>();
        AtomicReference<String> signature = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1.0/oauth2/accessToken", exchange ->
                sendJson(exchange, 200, "{\"accessToken\":\"test-token\",\"expireIn\":7200}"));
        server.createContext("/v2.0/doc/dentries/file-uuid/queryDentryId", exchange -> {
            locationQuery.set(exchange.getRequestURI().getRawQuery());
            sendJson(exchange, 200,
                    "{\"dentryUuid\":\"file-uuid\",\"dentryId\":\"dentry-1\",\"spaceId\":\"space-1\"}");
        });
        server.createContext("/v1.0/storage/spaces/space-1/dentries/dentry-1/downloadInfos/query", exchange -> {
            downloadInfoQuery.set(exchange.getRequestURI().getRawQuery());
            downloadInfoBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String url = "http://localhost:" + server.getAddress().getPort() + "/signed-file";
            sendJson(exchange, 200, "{\"protocol\":\"HEADER_SIGNATURE\",\"headerSignatureInfo\":{"
                    + "\"resourceUrls\":[\"" + url + "\"],"
                    + "\"headers\":{\"x-oss-signature\":\"signed-value\"}}}");
        });
        server.createContext("/signed-file", exchange -> {
            signature.set(exchange.getRequestHeaders().getFirst("x-oss-signature"));
            byte[] content = new byte[]{41, 42, 43};
            exchange.sendResponseHeaders(200, content.length);
            exchange.getResponseBody().write(content);
            exchange.close();
        });
        server.start();
        try {
            Path target = tempDir.resolve("physical.xlsx");
            DingtalkHttpClient client = apiClient(server);

            client.downloadDentryFile("operator-1", "file-uuid", target);

            assertThat(Files.readAllBytes(target)).containsExactly(41, 42, 43);
            assertThat(locationQuery.get()).isEqualTo("operatorId=operator-1");
            assertThat(downloadInfoQuery.get()).isEqualTo("unionId=operator-1");
            assertThat(downloadInfoBody.get()).contains("\"version\":1").contains("\"preferIntranet\":false");
            assertThat(signature.get()).isEqualTo("signed-value");
            assertThat(tempDir.resolve("physical.xlsx.part")).doesNotExist();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void downloadDentryFileRejectsUnsupportedProtocolAndEmptyPublicUrl() throws Exception {
        HttpServer server = dingtalkApiServer("{\"protocol\":\"URL\",\"headerSignatureInfo\":{"
                + "\"resourceUrls\":[],\"headers\":{}}}", 200);
        try {
            Path target = tempDir.resolve("unsupported.xlsx");

            assertDentryDownloadRejected(apiClient(server), target);

            assertThat(target).doesNotExist();
            assertThat(tempDir.resolve("unsupported.xlsx.part")).doesNotExist();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void downloadDentryFileRejectsDangerousSignatureHeader() throws Exception {
        HttpServer server = dingtalkApiServer("{\"protocol\":\"HEADER_SIGNATURE\",\"headerSignatureInfo\":{"
                + "\"resourceUrls\":[\"https://localhost/file\"],"
                + "\"headers\":{\"Connection\":\"keep-alive\"}}}", 200);
        try {
            assertDentryDownloadRejected(apiClient(server), tempDir.resolve("bad-header.xlsx"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void signedDentryDownloadRejectsCrossOriginRedirectWithoutLeakingHeaders() throws Exception {
        AtomicInteger redirectedRequests = new AtomicInteger();
        HttpServer redirectTarget = startServer("/target", exchange -> {
            redirectedRequests.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        HttpServer apiServer = HttpServer.create(new InetSocketAddress(0), 0);
        apiServer.createContext("/v1.0/oauth2/accessToken", exchange ->
                sendJson(exchange, 200, "{\"accessToken\":\"test-token\",\"expireIn\":7200}"));
        apiServer.createContext("/v2.0/doc/dentries/file-uuid/queryDentryId", exchange ->
                sendJson(exchange, 200,
                        "{\"dentryUuid\":\"file-uuid\",\"dentryId\":\"dentry-1\",\"spaceId\":\"space-1\"}"));
        apiServer.createContext("/v1.0/storage/spaces/space-1/dentries/dentry-1/downloadInfos/query", exchange -> {
            String url = "http://localhost:" + apiServer.getAddress().getPort() + "/redirect";
            sendJson(exchange, 200, "{\"protocol\":\"HEADER_SIGNATURE\",\"headerSignatureInfo\":{"
                    + "\"resourceUrls\":[\"" + url + "\"],\"headers\":{\"x-signature\":\"secret\"}}}");
        });
        apiServer.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location",
                    "http://localhost:" + redirectTarget.getAddress().getPort() + "/target");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        apiServer.start();
        try {
            assertDentryDownloadRejected(apiClient(apiServer), tempDir.resolve("redirected.xlsx"));
            assertThat(redirectedRequests.get()).isZero();
        } finally {
            apiServer.stop(0);
            redirectTarget.stop(0);
        }
    }

    @Test
    void downloadDentryFileMapsStorageApiFailureToDownloadError() throws Exception {
        HttpServer server = dingtalkApiServer("{\"code\":\"Forbidden\"}", 403);
        try {
            assertDentryDownloadRejected(apiClient(server), tempDir.resolve("forbidden.xlsx"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void safeApiNameRemovesQueryString() {
        DingtalkHttpClient client = client(properties());

        assertThat(client.safeApiName("/v2.0/wiki/nodes?operatorId=user&nextToken=secret"))
                .isEqualTo("/v2.0/wiki/nodes");
    }

    @Test
    void safeDownloadHostReturnsOnlyHost() {
        DingtalkHttpClient client = client(properties());

        assertThat(client.safeDownloadHost("https://example.dingtalk.com/file?signature=secret"))
                .isEqualTo("example.dingtalk.com");
    }

    @Test
    void safeErrorMessageRedactsUrls() {
        DingtalkHttpClient client = client(properties());

        String message = client.safeErrorMessage(new RuntimeException(
                "I/O error on GET request for \"https://example.dingtalk.com/file?signature=secret\": timeout"));

        assertThat(message)
                .doesNotContain("signature=secret")
                .isEqualTo("I/O error on GET request for \"<redacted-url>\": timeout");
    }

    private DingtalkExportProperties properties() {
        DingtalkExportProperties properties = new DingtalkExportProperties();
        properties.setAppKey("app-key");
        properties.setAppSecret("app-secret");
        properties.setHttpConnectTimeoutSeconds(1);
        properties.setHttpReadTimeoutSeconds(1);
        properties.setAllowedDownloadHosts(Set.of("localhost"));
        return properties;
    }

    private DingtalkHttpClient client(DingtalkExportProperties properties) {
        SafeRemoteDownloadPolicy policy = mock(SafeRemoteDownloadPolicy.class);
        when(policy.validate(any())).thenAnswer(invocation -> invocation.getArgument(0));
        return new DingtalkHttpClient(properties, policy, downloadHttpClient());
    }

    private DingtalkHttpClient apiClient(HttpServer server) {
        SafeRemoteDownloadPolicy policy = mock(SafeRemoteDownloadPolicy.class);
        when(policy.validate(any())).thenAnswer(invocation -> invocation.getArgument(0));
        return new DingtalkHttpClient(properties(), policy, downloadHttpClient(),
                "http://localhost:" + server.getAddress().getPort());
    }

    private HttpServer dingtalkApiServer(String downloadInfoResponse, int downloadInfoStatus) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1.0/oauth2/accessToken", exchange ->
                sendJson(exchange, 200, "{\"accessToken\":\"test-token\",\"expireIn\":7200}"));
        server.createContext("/v2.0/doc/dentries/file-uuid/queryDentryId", exchange ->
                sendJson(exchange, 200,
                        "{\"dentryUuid\":\"file-uuid\",\"dentryId\":\"dentry-1\",\"spaceId\":\"space-1\"}"));
        server.createContext("/v1.0/storage/spaces/space-1/dentries/dentry-1/downloadInfos/query", exchange ->
                sendJson(exchange, downloadInfoStatus, downloadInfoResponse));
        server.start();
        return server;
    }

    private void assertDentryDownloadRejected(DingtalkHttpClient client, Path target) {
        assertThatThrownBy(() -> client.downloadDentryFile("operator-1", "file-uuid", target))
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(ErrorCode.DINGTALK_DOWNLOAD_FAILED));
    }

    private void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, String json) throws java.io.IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private CloseableHttpClient downloadHttpClient() {
        Timeout timeout = Timeout.ofSeconds(1);
        var connectionManager = PoolingHttpClientConnectionManagerBuilder.create()
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(timeout)
                        .setSocketTimeout(timeout)
                        .build())
                .build();
        return HttpClients.custom()
                .setConnectionManager(connectionManager)
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setResponseTimeout(timeout)
                        .build())
                .disableRedirectHandling()
                .build();
    }

    private HttpServer startServer(String path, com.sun.net.httpserver.HttpHandler handler) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext(path, handler);
        server.start();
        return server;
    }

    private void assertDownloadRejected(DingtalkHttpClient client,
                                        HttpServer server,
                                        String path,
                                        Path target) {
        String url = "http://localhost:" + server.getAddress().getPort() + path;
        assertThatThrownBy(() -> client.downloadFile(url, target))
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(ErrorCode.DINGTALK_DOWNLOAD_FAILED));
    }
}

package com.example.dataplatform.dingtalk.client;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class DingtalkHttpClientTests {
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
            DingtalkHttpClient client = new DingtalkHttpClient(properties());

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
    void safeApiNameRemovesQueryString() {
        DingtalkHttpClient client = new DingtalkHttpClient(properties());

        assertThat(client.safeApiName("/v2.0/wiki/nodes?operatorId=user&nextToken=secret"))
                .isEqualTo("/v2.0/wiki/nodes");
    }

    @Test
    void safeDownloadHostReturnsOnlyHost() {
        DingtalkHttpClient client = new DingtalkHttpClient(properties());

        assertThat(client.safeDownloadHost("https://example.dingtalk.com/file?signature=secret"))
                .isEqualTo("example.dingtalk.com");
    }

    @Test
    void safeErrorMessageRedactsUrls() {
        DingtalkHttpClient client = new DingtalkHttpClient(properties());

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
        return properties;
    }
}

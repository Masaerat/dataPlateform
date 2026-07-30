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
            DingtalkExportProperties properties = new DingtalkExportProperties();
            properties.setAppKey("app-key");
            properties.setAppSecret("app-secret");
            properties.setHttpConnectTimeoutSeconds(1);
            properties.setHttpReadTimeoutSeconds(1);
            DingtalkHttpClient client = new DingtalkHttpClient(properties);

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
}

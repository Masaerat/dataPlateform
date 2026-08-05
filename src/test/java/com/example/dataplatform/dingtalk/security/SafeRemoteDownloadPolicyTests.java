package com.example.dataplatform.dingtalk.security;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SafeRemoteDownloadPolicyTests {
    @Test
    void acceptsAllowlistedHttpsHostResolvedToPublicAddress() throws Exception {
        SafeRemoteDownloadPolicy policy = policy(Set.of("downloads.example.com"), "8.8.8.8");

        assertThat(policy.validate(URI.create("https://downloads.example.com/file.zip")))
                .isEqualTo(URI.create("https://downloads.example.com/file.zip"));
    }

    @Test
    void rejectsNonHttpsUrl() throws Exception {
        SafeRemoteDownloadPolicy policy = policy(Set.of("downloads.example.com"), "8.8.8.8");

        assertRejected(policy, "http://downloads.example.com/file.zip");
    }

    @Test
    void rejectsHostOutsideAllowlist() throws Exception {
        SafeRemoteDownloadPolicy policy = policy(Set.of("downloads.example.com"), "8.8.8.8");

        assertRejected(policy, "https://other.example.com/file.zip");
    }

    @Test
    void rejectsLocalhostAndPrivateOrSpecialAddresses() throws Exception {
        for (String address : Set.of(
                "127.0.0.1",
                "169.254.169.254",
                "10.1.2.3",
                "172.16.1.2",
                "192.168.1.2",
                "224.0.0.1",
                "::1",
                "fc00::1")) {
            SafeRemoteDownloadPolicy policy = policy(Set.of("downloads.example.com"), address);

            assertRejected(policy, "https://downloads.example.com/file.zip");
        }
    }

    @Test
    void rejectsLiteralLocalhostEvenWhenAllowlisted() throws Exception {
        SafeRemoteDownloadPolicy policy = policy(Set.of("localhost"), "127.0.0.1");

        assertRejected(policy, "https://localhost/file.zip");
    }

    private SafeRemoteDownloadPolicy policy(Set<String> allowedHosts, String... addresses) throws Exception {
        DingtalkExportProperties properties = new DingtalkExportProperties();
        properties.setAllowedDownloadHosts(allowedHosts);
        InetAddress[] resolved = new InetAddress[addresses.length];
        for (int index = 0; index < addresses.length; index++) {
            resolved[index] = InetAddress.getByName(addresses[index]);
        }
        return new SafeRemoteDownloadPolicy(properties, host -> resolved);
    }

    private void assertRejected(SafeRemoteDownloadPolicy policy, String candidate) {
        assertThatThrownBy(() -> policy.validate(URI.create(candidate)))
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(ErrorCode.DINGTALK_DOWNLOAD_FAILED));
    }
}

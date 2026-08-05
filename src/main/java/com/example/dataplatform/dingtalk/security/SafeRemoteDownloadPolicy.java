package com.example.dataplatform.dingtalk.security;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 对远程下载地址执行协议、主机允许列表和 DNS 解析结果校验。
 */
@Component
public class SafeRemoteDownloadPolicy {
    private final Set<String> allowedHosts;
    private final HostAddressResolver addressResolver;

    @Autowired
    public SafeRemoteDownloadPolicy(DingtalkExportProperties properties) {
        this(properties, InetAddress::getAllByName);
    }

    SafeRemoteDownloadPolicy(DingtalkExportProperties properties, HostAddressResolver addressResolver) {
        this.allowedHosts = properties.getAllowedDownloadHosts().stream()
                .filter(host -> host != null && !host.isBlank())
                .map(host -> host.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        this.addressResolver = addressResolver;
    }

    /**
     * 校验候选下载地址，校验通过时返回原地址。
     */
    public URI validate(URI candidate) {
        if (candidate == null
                || !"https".equalsIgnoreCase(candidate.getScheme())
                || candidate.getHost() == null
                || candidate.getHost().isBlank()
                || candidate.getUserInfo() != null) {
            throw rejected("下载地址必须是有效的 HTTPS 地址");
        }

        try {
            resolveValidatedAddresses(candidate.getHost());
        } catch (UnknownHostException exception) {
            throw rejected(exception.getMessage());
        }
        return candidate;
    }

    /**
     * 解析并校验实际连接要使用的地址，调用方必须直接使用返回结果建连。
     */
    public InetAddress[] resolveValidatedAddresses(String candidateHost) throws UnknownHostException {
        if (candidateHost == null || candidateHost.isBlank()) {
            throw new UnknownHostException("下载地址主机为空");
        }
        String host = candidateHost.toLowerCase(Locale.ROOT);
        if (!allowedHosts.contains(host)) {
            throw rejectedHost("下载地址主机不在允许列表中: " + host);
        }

        InetAddress[] addresses;
        try {
            addresses = addressResolver.resolve(host);
        } catch (UnknownHostException exception) {
            throw rejectedHost("下载地址主机无法解析: " + host);
        }
        if (addresses == null || addresses.length == 0) {
            throw rejectedHost("下载地址主机没有可用解析结果: " + host);
        }
        for (InetAddress address : addresses) {
            if (!isPublicAddress(address)) {
                throw rejectedHost("下载地址解析到了非公网地址: " + host);
            }
        }
        return addresses.clone();
    }

    private boolean isPublicAddress(InetAddress address) {
        return address != null
                && !address.isAnyLocalAddress()
                && !address.isLoopbackAddress()
                && !address.isLinkLocalAddress()
                && !address.isSiteLocalAddress()
                && !address.isMulticastAddress()
                && !isIpv6UniqueLocal(address);
    }

    private boolean isIpv6UniqueLocal(InetAddress address) {
        if (!(address instanceof Inet6Address)) {
            return false;
        }
        int firstByte = address.getAddress()[0] & 0xff;
        return (firstByte & 0xfe) == 0xfc;
    }

    private BusinessException rejected(String message) {
        return new BusinessException(ErrorCode.DINGTALK_DOWNLOAD_FAILED, message);
    }

    private UnknownHostException rejectedHost(String message) {
        return new UnknownHostException(message);
    }

    @FunctionalInterface
    interface HostAddressResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }
}

package com.example.dataplatform.documentdelivery.idempotency;

import com.example.dataplatform.documentdelivery.domain.dto.DocumentDeliveryCreateRequest;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentRefreshPolicy;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 根据规范化后的创建请求生成稳定指纹。
 */
@Component
public class DocumentDeliveryRequestFingerprint {
    /**
     * 生成包含路径、递归选项和刷新策略的 SHA-256 指纹。
     */
    public String fingerprint(DocumentDeliveryCreateRequest request) {
        boolean includeSubfolders = request.getIncludeSubfolders() == null || request.getIncludeSubfolders();
        DocumentRefreshPolicy refreshPolicy = request.getRefreshPolicy() == null
                ? DocumentRefreshPolicy.REFRESH_IF_STALE
                : request.getRefreshPolicy();
        String path = request.getPath() == null ? "" : request.getPath();
        String canonical = path.length() + ":" + path
                + "|" + includeSubfolders
                + "|" + refreshPolicy.name();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("当前 Java 运行环境不支持 SHA-256", exception);
        }
    }
}

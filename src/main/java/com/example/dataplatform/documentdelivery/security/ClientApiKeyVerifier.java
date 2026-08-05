package com.example.dataplatform.documentdelivery.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 使用常量时间比较校验客户端 API Key 的 SHA-256 摘要。
 */
public class ClientApiKeyVerifier {
    public boolean matches(String apiKey, String expectedHash) {
        if (apiKey == null || expectedHash == null) {
            return false;
        }
        try {
            byte[] expected = HexFormat.of().parseHex(expectedHash);
            byte[] actual = MessageDigest.getInstance("SHA-256")
                    .digest(apiKey.getBytes(StandardCharsets.UTF_8));
            return MessageDigest.isEqual(actual, expected);
        } catch (IllegalArgumentException exception) {
            return false;
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}

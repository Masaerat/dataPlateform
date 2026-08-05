package com.example.dataplatform.documentdelivery.security;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.RequestScope;

/**
 * 提供当前请求中已经通过鉴权的调用系统身份。
 */
@Component
@RequestScope
public class ClientRequestContext {
    public static final String CLIENT_ID_ATTRIBUTE =
            ClientRequestContext.class.getName() + ".clientId";
    private final HttpServletRequest request;

    public ClientRequestContext(HttpServletRequest request) {
        this.request = request;
    }

    public String requireClientId() {
        Object clientId = request.getAttribute(CLIENT_ID_ATTRIBUTE);
        if (!(clientId instanceof String value) || value.isBlank()) {
            throw new BusinessException(
                    ErrorCode.DOCUMENT_DELIVERY_UNAUTHORIZED,
                    "文档交付客户端身份不存在。");
        }
        return value;
    }
}

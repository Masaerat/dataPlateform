package com.example.dataplatform.documentdelivery.security;

import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.common.result.ApiError;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 校验文档交付接口的调用系统凭证。
 */
public class ClientAuthenticationFilter extends OncePerRequestFilter {
    private static final String CLIENT_ID_HEADER = "X-Client-Id";
    private static final String API_KEY_HEADER = "X-Api-Key";
    private static final String API_PATH = "/api/document-deliveries";

    private final DocumentDeliveryClientMapper clientMapper;
    private final ClientApiKeyVerifier apiKeyVerifier;
    private final ObjectMapper objectMapper;

    public ClientAuthenticationFilter(DocumentDeliveryClientMapper clientMapper,
                                      ClientApiKeyVerifier apiKeyVerifier,
                                      ObjectMapper objectMapper) {
        this.clientMapper = clientMapper;
        this.apiKeyVerifier = apiKeyVerifier;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String requestUri = request.getRequestURI();
        String contextPath = request.getContextPath();
        String applicationPath = !contextPath.isEmpty() && requestUri.startsWith(contextPath)
                ? requestUri.substring(contextPath.length())
                : requestUri;
        return !applicationPath.equals(API_PATH)
                && !applicationPath.startsWith(API_PATH + "/")
                && !applicationPath.startsWith(API_PATH + ";");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String clientId = request.getHeader(CLIENT_ID_HEADER);
        String apiKey = request.getHeader(API_KEY_HEADER);
        if (clientId == null || clientId.isBlank() || apiKey == null || apiKey.isBlank()) {
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED,
                    ErrorCode.DOCUMENT_DELIVERY_UNAUTHORIZED, "缺少文档交付客户端凭证。");
            return;
        }

        DocumentDeliveryClient client = clientMapper.findByClientId(clientId.trim());
        if (client == null || !apiKeyVerifier.matches(apiKey, client.getApiKeyHash())) {
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED,
                    ErrorCode.DOCUMENT_DELIVERY_UNAUTHORIZED, "文档交付客户端凭证无效。");
            return;
        }
        if (!Boolean.TRUE.equals(client.getEnabled())) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN,
                    ErrorCode.DOCUMENT_DELIVERY_CLIENT_DISABLED, "文档交付客户端已停用。");
            return;
        }

        request.setAttribute(ClientRequestContext.CLIENT_ID_ATTRIBUTE, client.getClientId());
        filterChain.doFilter(request, response);
    }

    private void writeError(HttpServletResponse response,
                            int status,
                            ErrorCode errorCode,
                            String message) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), ApiError.of(errorCode.name(), message));
    }
}

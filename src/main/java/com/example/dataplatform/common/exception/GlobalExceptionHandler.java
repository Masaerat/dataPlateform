package com.example.dataplatform.common.exception;

import com.example.dataplatform.common.result.ApiError;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 统一捕获控制器异常并转换为标准错误响应。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {
    /**
     * 处理业务异常并返回对应的接口错误响应。
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiError> handleBusinessException(BusinessException exception) {
        HttpStatus status = switch (exception.getErrorCode()) {
            case NOT_FOUND, DOCUMENT_DELIVERY_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case DOCUMENT_DELIVERY_EXPIRED -> HttpStatus.GONE;
            case DOCUMENT_DELIVERY_BUSY -> HttpStatus.SERVICE_UNAVAILABLE;
            case DOCUMENT_DELIVERY_IDEMPOTENCY_CONFLICT -> HttpStatus.CONFLICT;
            case DOCUMENT_DELIVERY_UNAUTHORIZED -> HttpStatus.UNAUTHORIZED;
            case DOCUMENT_DELIVERY_CLIENT_DISABLED, DOCUMENT_DELIVERY_PATH_FORBIDDEN -> HttpStatus.FORBIDDEN;
            default -> HttpStatus.BAD_REQUEST;
        };
        return ResponseEntity.status(status)
                .body(ApiError.of(exception.getErrorCode().name(), exception.getMessage()));
    }

    /**
     * 处理必填请求头缺失并返回统一参数错误。
     */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ApiError> handleMissingRequestHeaderException(MissingRequestHeaderException exception) {
        return ResponseEntity.badRequest()
                .body(ApiError.of(ErrorCode.PARAM_ERROR.name(), exception.getHeaderName() + " 请求头不能为空"));
    }

    /**
     * 处理请求参数校验异常并返回首个字段错误。
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidationException(MethodArgumentNotValidException exception) {
        String message = exception.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(error -> error.getField() + " " + error.getDefaultMessage())
                .orElse("Request validation failed");
        return ResponseEntity.badRequest().body(ApiError.of(ErrorCode.PARAM_ERROR.name(), message));
    }

    /**
     * 处理 JSON 请求体无法读取或枚举值无法转换等错误。
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> handleHttpMessageNotReadableException(HttpMessageNotReadableException exception) {
        return ResponseEntity.badRequest().body(ApiError.of(ErrorCode.PARAM_ERROR.name(), "Request body is invalid"));
    }

    /**
     * 处理未预期异常并隐藏内部错误细节。
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleException(Exception exception) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiError.of(ErrorCode.INTERNAL_ERROR.name(), "Internal server error"));
    }
}

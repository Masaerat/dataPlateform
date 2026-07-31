package com.example.dataplatform.common.result;

/**
 * 统一的接口错误响应包装对象。
 */
public record ApiError(ErrorBody error) {
    /**
     * 创建标准接口错误响应对象。
     */
    public static ApiError of(String code, String message) {
        return new ApiError(new ErrorBody(code, message));
    }

    /**
     * 接口错误响应中的错误码和错误消息主体。
     */
    public record ErrorBody(String code, String message) {
    }
}

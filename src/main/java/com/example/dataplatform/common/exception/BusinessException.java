package com.example.dataplatform.common.exception;

/**
 * 携带业务错误码的运行时异常，用于在全局异常处理器中转换为接口错误响应。
 */
public class BusinessException extends RuntimeException {
    private final ErrorCode errorCode;

    /**
     * 创建 BusinessException 实例并注入所需依赖。
     */
    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    /**
     * 返回用于接口响应和错误分支判断的业务错误码。
     */
    public ErrorCode getErrorCode() {
        return errorCode;
    }
}

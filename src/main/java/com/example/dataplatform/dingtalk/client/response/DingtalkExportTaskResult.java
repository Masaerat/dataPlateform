package com.example.dataplatform.dingtalk.client.response;

/**
 * 钉钉文档导出任务轮询接口的返回结果。
 */
public record DingtalkExportTaskResult(String status, String downloadUrl, String errorMessage) {
    /**
     * 判断钉钉导出任务是否成功。
     */
    public boolean isSuccess() {
        return "success".equalsIgnoreCase(status);
    }

    /**
     * 判断钉钉导出任务是否失败。
     */
    public boolean isFailed() {
        return "failed".equalsIgnoreCase(status);
    }
}

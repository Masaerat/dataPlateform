package com.example.dataplatform.dingtalk.client.response;

/**
 * 钉钉文档导出提交接口的返回结果。
 */
public record DingtalkExportSubmitResult(String taskId, String downloadUrl) {
}

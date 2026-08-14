package com.example.dataplatform.dingtalk.client;

import com.example.dataplatform.dingtalk.client.response.DingtalkExportSubmitResult;
import com.example.dataplatform.dingtalk.client.response.DingtalkExportTaskResult;
import com.example.dataplatform.dingtalk.client.response.DingtalkNode;
import com.example.dataplatform.dingtalk.client.response.DingtalkNodePage;
import com.example.dataplatform.dingtalk.client.response.DingtalkWorkspace;

import java.nio.file.Path;

/**
 * 钉钉开放 API 访问能力抽象，便于在业务服务和测试中替换具体实现。
 */
public interface DingtalkClient {
    DingtalkNodePage<DingtalkWorkspace> listWorkspaces(String operatorId, String nextToken);

    DingtalkNodePage<DingtalkNode> listNodes(String operatorId, String parentNodeId, String nextToken);

    /**
     * 提交指定格式的钉钉文档导出任务。
     */
    default DingtalkExportSubmitResult submitExport(String operatorId, String dentryUuid, String targetFormat) {
        if ("docx".equals(targetFormat)) {
            return submitDocxExport(operatorId, dentryUuid);
        }
        throw new UnsupportedOperationException("submitExport is not supported by this client");
    }

    /**
     * 提交钉钉 DOCX 格式导出任务。
     */
    default DingtalkExportSubmitResult submitDocxExport(String operatorId, String dentryUuid) {
        throw new UnsupportedOperationException("submitDocxExport is not supported by this client");
    }

    /**
     * 查询钉钉异步导出任务状态。
     */
    default DingtalkExportTaskResult queryExportTask(String operatorId, String taskId) {
        throw new UnsupportedOperationException("queryExportTask is not supported by this client");
    }

    /**
     * 下载钉钉导出的文件到本地目标路径。
     */
    default void downloadFile(String downloadUrl, Path targetFile) {
        throw new UnsupportedOperationException("downloadFile is not supported by this client");
    }

    /**
     * 下载知识库中的物理文件到本地目标路径。
     */
    default void downloadDentryFile(String operatorId, String dentryUuid, Path targetFile) {
        throw new UnsupportedOperationException("downloadDentryFile is not supported by this client");
    }
}

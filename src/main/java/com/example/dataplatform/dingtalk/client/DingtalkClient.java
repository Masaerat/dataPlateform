package com.example.dataplatform.dingtalk.client;

import com.example.dataplatform.dingtalk.client.response.DingtalkExportSubmitResult;
import com.example.dataplatform.dingtalk.client.response.DingtalkExportTaskResult;
import com.example.dataplatform.dingtalk.client.response.DingtalkNode;
import com.example.dataplatform.dingtalk.client.response.DingtalkNodePage;
import com.example.dataplatform.dingtalk.client.response.DingtalkWorkspace;

import java.nio.file.Path;

public interface DingtalkClient {
    DingtalkNodePage<DingtalkWorkspace> listWorkspaces(String operatorId, String nextToken);

    DingtalkNodePage<DingtalkNode> listNodes(String operatorId, String parentNodeId, String nextToken);

    default DingtalkExportSubmitResult submitExport(String operatorId, String dentryUuid, String targetFormat) {
        if ("docx".equals(targetFormat)) {
            return submitDocxExport(operatorId, dentryUuid);
        }
        throw new UnsupportedOperationException("submitExport is not supported by this client");
    }

    default DingtalkExportSubmitResult submitDocxExport(String operatorId, String dentryUuid) {
        throw new UnsupportedOperationException("submitDocxExport is not supported by this client");
    }

    default DingtalkExportTaskResult queryExportTask(String operatorId, String taskId) {
        throw new UnsupportedOperationException("queryExportTask is not supported by this client");
    }

    default void downloadFile(String downloadUrl, Path targetFile) {
        throw new UnsupportedOperationException("downloadFile is not supported by this client");
    }
}

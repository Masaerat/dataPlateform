package com.example.dataplatform.service.dingtalk;

import com.example.dataplatform.service.dingtalk.model.DingtalkExportSubmitResult;
import com.example.dataplatform.service.dingtalk.model.DingtalkExportTaskResult;
import com.example.dataplatform.service.dingtalk.model.DingtalkNode;
import com.example.dataplatform.service.dingtalk.model.DingtalkNodePage;
import com.example.dataplatform.service.dingtalk.model.DingtalkWorkspace;

import java.nio.file.Path;

public interface DingtalkClient {
    DingtalkNodePage<DingtalkWorkspace> listWorkspaces(String operatorId, String nextToken);

    DingtalkNodePage<DingtalkNode> listNodes(String operatorId, String parentNodeId, String nextToken);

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

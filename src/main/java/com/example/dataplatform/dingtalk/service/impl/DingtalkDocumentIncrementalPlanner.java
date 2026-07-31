package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkDocumentSyncState;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.domain.internal.CollectedDingtalkDocument;
import com.example.dataplatform.dingtalk.domain.internal.DingtalkDocumentExportPlan;
import com.example.dataplatform.dingtalk.mapper.DingtalkDocumentSyncStateMapper;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * 根据远端文档信息和本地同步状态生成增量导出计划。
 */
@Service
public class DingtalkDocumentIncrementalPlanner {
    private final DingtalkDocumentSyncStateMapper syncStateMapper;

    /**
     * 创建 DingtalkDocumentIncrementalPlanner 实例并注入所需依赖。
     */
    public DingtalkDocumentIncrementalPlanner(DingtalkDocumentSyncStateMapper syncStateMapper) {
        this.syncStateMapper = syncStateMapper;
    }

    /**
     * 为采集到的远端文档批量生成待导出或跳过的执行计划。
     */
    public List<DingtalkDocumentExportPlan> createPlan(String workspaceName, List<CollectedDingtalkDocument> documents) {
        return documents.stream()
                .map(document -> planFor(workspaceName, document))
                .toList();
    }

    /**
     * 根据同步状态、远端版本和本地文件存在性决定单篇文档是否需要重新导出。
     */
    private DingtalkDocumentExportPlan planFor(String workspaceName, CollectedDingtalkDocument document) {
        DingtalkDocumentSyncState state = syncStateMapper.findByWorkspaceAndDentryUuid(workspaceName, document.dentryUuid());
        if (state == null) {
            return new DingtalkDocumentExportPlan(document, DingtalkExportDocumentStatus.PENDING);
        }
        String localPath = state.getLocalPath();
        if (!Objects.equals(state.getRemoteVersion(), document.remoteVersion())) {
            return new DingtalkDocumentExportPlan(document, DingtalkExportDocumentStatus.PENDING, localPath);
        }
        if (!Objects.equals(state.getRemoteUpdatedAt(), document.remoteUpdatedAt())) {
            return new DingtalkDocumentExportPlan(document, DingtalkExportDocumentStatus.PENDING, localPath);
        }
        if (!localReadmeExists(localPath)) {
            return new DingtalkDocumentExportPlan(document, DingtalkExportDocumentStatus.PENDING, localPath);
        }
        return new DingtalkDocumentExportPlan(document, DingtalkExportDocumentStatus.SKIPPED, localPath);
    }

    /**
     * 判断上次导出的本地目录中是否仍存在 Markdown 主文件。
     */
    private boolean localReadmeExists(String localPath) {
        if (localPath == null || localPath.isBlank()) {
            return false;
        }
        try {
            return Files.isRegularFile(Path.of(localPath).resolve("README.md"));
        } catch (Exception exception) {
            return false;
        }
    }
}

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

@Service
public class DingtalkDocumentIncrementalPlanner {
    private final DingtalkDocumentSyncStateMapper syncStateMapper;

    public DingtalkDocumentIncrementalPlanner(DingtalkDocumentSyncStateMapper syncStateMapper) {
        this.syncStateMapper = syncStateMapper;
    }

    public List<DingtalkDocumentExportPlan> createPlan(String workspaceName, List<CollectedDingtalkDocument> documents) {
        return documents.stream()
                .map(document -> planFor(workspaceName, document))
                .toList();
    }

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

package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.dingtalk.client.DingtalkClient;
import com.example.dataplatform.dingtalk.client.response.DingtalkExportSubmitResult;
import com.example.dataplatform.dingtalk.client.response.DingtalkExportTaskResult;
import com.example.dataplatform.dingtalk.client.response.DingtalkNode;
import com.example.dataplatform.dingtalk.client.response.DingtalkNodePage;
import com.example.dataplatform.dingtalk.client.response.DingtalkWorkspace;
import com.example.dataplatform.dingtalk.domain.internal.ParsedWikiPath;
import com.example.dataplatform.dingtalk.domain.internal.ResolvedWikiFolder;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DingtalkWikiPathResolverTests {
    @Test
    void resolvesFolderByWorkspaceAndPathSegments() {
        DingtalkClient client = new FakeDingtalkClient();
        DingtalkWikiPathResolver resolver = new DingtalkWikiPathResolver(client);

        ResolvedWikiFolder folder = resolver.resolve(
                "operator-1",
                new ParsedWikiPath("Software_AI", List.of("AI Docs", "Version Docs"))
        );

        assertThat(folder.workspaceName()).isEqualTo("Software_AI");
        assertThat(folder.nodeId()).isEqualTo("folder-version");
    }

    @Test
    void missingWorkspaceThrowsBusinessException() {
        DingtalkWikiPathResolver resolver = new DingtalkWikiPathResolver(new FakeDingtalkClient());

        assertThatThrownBy(() -> resolver.resolve("operator-1", new ParsedWikiPath("missing-workspace", List.of())))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.DINGTALK_WORKSPACE_NOT_FOUND);
    }

    private static class FakeDingtalkClient implements DingtalkClient {
        @Override
        public DingtalkNodePage<DingtalkWorkspace> listWorkspaces(String operatorId, String nextToken) {
            return new DingtalkNodePage<>(List.of(new DingtalkWorkspace("workspace-1", "Software_AI", "root-1")), null);
        }

        @Override
        public DingtalkNodePage<DingtalkNode> listNodes(String operatorId, String parentNodeId, String nextToken) {
            if ("root-1".equals(parentNodeId)) {
                return new DingtalkNodePage<>(List.of(new DingtalkNode("folder-ai", "AI Docs", "FOLDER")), null);
            }
            if ("folder-ai".equals(parentNodeId)) {
                return new DingtalkNodePage<>(List.of(new DingtalkNode("folder-version", "Version Docs", "FOLDER")), null);
            }
            return new DingtalkNodePage<>(List.of(), null);
        }

        @Override
        public DingtalkExportSubmitResult submitExport(String operatorId, String dentryUuid, String targetFormat) {
            return null;
        }

        @Override
        public DingtalkExportTaskResult queryExportTask(String operatorId, String taskId) {
            return null;
        }

        @Override
        public void downloadFile(String downloadUrl, Path targetFile) {
        }
    }
}

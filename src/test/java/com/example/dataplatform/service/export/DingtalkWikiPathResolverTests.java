package com.example.dataplatform.service.export;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.service.dingtalk.DingtalkClient;
import com.example.dataplatform.service.dingtalk.model.DingtalkNode;
import com.example.dataplatform.service.dingtalk.model.DingtalkNodePage;
import com.example.dataplatform.service.dingtalk.model.DingtalkWorkspace;
import com.example.dataplatform.service.export.impl.DefaultDingtalkWikiPathResolver;
import com.example.dataplatform.service.export.model.ParsedWikiPath;
import com.example.dataplatform.service.export.model.ResolvedWikiFolder;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DingtalkWikiPathResolverTests {
    @Test
    void resolvesFolderByWorkspaceAndPathSegments() {
        DingtalkClient client = new FakeDingtalkClient();
        DingtalkWikiPathResolver resolver = new DefaultDingtalkWikiPathResolver(client);

        ResolvedWikiFolder folder = resolver.resolve(
                "operator-1",
                new ParsedWikiPath("软件部_AI应用", List.of("AI应用", "版本资料"))
        );

        assertThat(folder.workspaceName()).isEqualTo("软件部_AI应用");
        assertThat(folder.nodeId()).isEqualTo("folder-version");
    }

    @Test
    void missingWorkspaceThrowsBusinessException() {
        DingtalkWikiPathResolver resolver = new DefaultDingtalkWikiPathResolver(new FakeDingtalkClient());

        assertThatThrownBy(() -> resolver.resolve("operator-1", new ParsedWikiPath("不存在", List.of())))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.DINGTALK_WORKSPACE_NOT_FOUND);
    }

    private static class FakeDingtalkClient implements DingtalkClient {
        @Override
        public DingtalkNodePage<DingtalkWorkspace> listWorkspaces(String operatorId, String nextToken) {
            return new DingtalkNodePage<>(List.of(new DingtalkWorkspace("workspace-1", "软件部_AI应用", "root-1")), null);
        }

        @Override
        public DingtalkNodePage<DingtalkNode> listNodes(String operatorId, String parentNodeId, String nextToken) {
            if ("root-1".equals(parentNodeId)) {
                return new DingtalkNodePage<>(List.of(new DingtalkNode("folder-ai", "AI应用", "FOLDER")), null);
            }
            if ("folder-ai".equals(parentNodeId)) {
                return new DingtalkNodePage<>(List.of(new DingtalkNode("folder-version", "版本资料", "FOLDER")), null);
            }
            return new DingtalkNodePage<>(List.of(), null);
        }
    }
}

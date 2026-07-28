package com.example.dataplatform.service.export;

import com.example.dataplatform.service.dingtalk.DingtalkClient;
import com.example.dataplatform.service.dingtalk.model.DingtalkNode;
import com.example.dataplatform.service.dingtalk.model.DingtalkNodePage;
import com.example.dataplatform.service.dingtalk.model.DingtalkWorkspace;
import com.example.dataplatform.service.export.impl.DefaultDingtalkDocumentCollector;
import com.example.dataplatform.service.export.model.CollectedDingtalkDocument;
import com.example.dataplatform.service.export.model.ResolvedWikiFolder;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DingtalkDocumentCollectorTests {
    @Test
    void recursivelyCollectsDocumentsWhenEnabled() {
        DingtalkDocumentCollector collector = new DefaultDingtalkDocumentCollector(new FakeDingtalkClient());

        List<CollectedDingtalkDocument> documents = collector.collect(
                "operator-1",
                new ResolvedWikiFolder("软件部_AI应用", List.of("版本资料"), "folder-version"),
                true
        );

        assertThat(documents).extracting(CollectedDingtalkDocument::dentryUuid)
                .containsExactly("doc-a", "doc-b");
    }

    private static class FakeDingtalkClient implements DingtalkClient {
        @Override
        public DingtalkNodePage<DingtalkWorkspace> listWorkspaces(String operatorId, String nextToken) {
            return new DingtalkNodePage<>(List.of(), null);
        }

        @Override
        public DingtalkNodePage<DingtalkNode> listNodes(String operatorId, String parentNodeId, String nextToken) {
            if ("folder-version".equals(parentNodeId)) {
                return new DingtalkNodePage<>(List.of(
                        new DingtalkNode("doc-a", "文档A", "FILE"),
                        new DingtalkNode("folder-child", "子目录", "FOLDER")
                ), null);
            }
            if ("folder-child".equals(parentNodeId)) {
                return new DingtalkNodePage<>(List.of(new DingtalkNode("doc-b", "文档B", "FILE")), null);
            }
            return new DingtalkNodePage<>(List.of(), null);
        }
    }
}

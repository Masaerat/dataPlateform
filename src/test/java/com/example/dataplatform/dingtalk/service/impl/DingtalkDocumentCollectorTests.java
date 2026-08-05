package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DocumentDeliveryProperties;
import com.example.dataplatform.dingtalk.client.DingtalkClient;
import com.example.dataplatform.dingtalk.client.response.DingtalkExportSubmitResult;
import com.example.dataplatform.dingtalk.client.response.DingtalkExportTaskResult;
import com.example.dataplatform.dingtalk.client.response.DingtalkNode;
import com.example.dataplatform.dingtalk.client.response.DingtalkNodePage;
import com.example.dataplatform.dingtalk.client.response.DingtalkWorkspace;
import com.example.dataplatform.dingtalk.domain.internal.CollectedDingtalkDocument;
import com.example.dataplatform.dingtalk.domain.internal.ResolvedWikiFolder;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DingtalkDocumentCollectorTests {
    @Test
    void recursivelyCollectsDocumentsWhenEnabled() {
        DingtalkDocumentCollector collector = new DingtalkDocumentCollector(
                new FakeDingtalkClient(), new DocumentDeliveryProperties());

        List<CollectedDingtalkDocument> documents = collector.collect(
                "operator-1",
                new ResolvedWikiFolder("Software_AI", List.of("AI Docs"), "folder-version"),
                true
        );

        assertThat(documents).extracting(CollectedDingtalkDocument::dentryUuid)
                .containsExactly("doc-a", "doc-b");
    }

    @Test
    void rejectsCollectionBeyondMaximumDocumentsPerJob() {
        DocumentDeliveryProperties properties = new DocumentDeliveryProperties();
        properties.setMaxDocumentsPerJob(1);
        DingtalkDocumentCollector collector = new DingtalkDocumentCollector(new FakeDingtalkClient(), properties);

        assertThatThrownBy(() -> collector.collect(
                "operator-1",
                new ResolvedWikiFolder("Software_AI", List.of("AI Docs"), "folder-version"),
                true
        )).isInstanceOfSatisfying(BusinessException.class, exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.DOCUMENT_DELIVERY_LIMIT_EXCEEDED));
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
                        new DingtalkNode("doc-a", "Document A", "FILE"),
                        new DingtalkNode("folder-child", "Child Folder", "FOLDER")
                ), null);
            }
            if ("folder-child".equals(parentNodeId)) {
                return new DingtalkNodePage<>(List.of(new DingtalkNode("doc-b", "Document B", "FILE")), null);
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

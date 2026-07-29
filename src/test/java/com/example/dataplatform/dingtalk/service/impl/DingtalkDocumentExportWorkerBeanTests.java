package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.dingtalk.client.DingtalkClient;
import com.example.dataplatform.dingtalk.client.response.DingtalkNode;
import com.example.dataplatform.dingtalk.client.response.DingtalkNodePage;
import com.example.dataplatform.dingtalk.client.response.DingtalkWorkspace;
import com.example.dataplatform.dingtalk.service.impl.DingtalkDocumentExportWorker;
import com.example.dataplatform.component.document.DocxImageExtractor;
import com.example.dataplatform.component.file.LocalExportWriter;
import com.example.dataplatform.component.document.MarkdownImageLocalizer;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DingtalkDocumentExportWorkerBeanTests {
    @Test
    void springCanCreateWorkerBeanWithProductionConstructor() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(DingtalkClient.class, FakeDingtalkClient::new);
            context.registerBean(LocalExportWriter.class, LocalExportWriter::new);
            context.registerBean(DocxImageExtractor.class, DocxImageExtractor::new);
            context.registerBean(MarkdownImageLocalizer.class, MarkdownImageLocalizer::new);
            context.registerBean(DingtalkExportProperties.class, DingtalkExportProperties::new);
            context.registerBean(DingtalkDocumentExportWorker.class);

            context.refresh();

            assertThat(context.getBean(DingtalkDocumentExportWorker.class))
                    .isInstanceOf(DingtalkDocumentExportWorker.class);
        }
    }

    private static class FakeDingtalkClient implements DingtalkClient {
        @Override
        public DingtalkNodePage<DingtalkWorkspace> listWorkspaces(String operatorId, String nextToken) {
            return new DingtalkNodePage<>(List.of(), null);
        }

        @Override
        public DingtalkNodePage<DingtalkNode> listNodes(String operatorId, String parentNodeId, String nextToken) {
            return new DingtalkNodePage<>(List.of(), null);
        }

        @Override
        public void downloadFile(String downloadUrl, Path targetFile) {
        }
    }
}

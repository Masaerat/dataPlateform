package com.example.dataplatform.service.export.impl;

import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.service.dingtalk.DingtalkClient;
import com.example.dataplatform.service.dingtalk.model.DingtalkNode;
import com.example.dataplatform.service.dingtalk.model.DingtalkNodePage;
import com.example.dataplatform.service.dingtalk.model.DingtalkWorkspace;
import com.example.dataplatform.service.export.DingtalkDocumentExportWorker;
import com.example.dataplatform.service.export.DocxToMarkdownConverter;
import com.example.dataplatform.service.export.LocalExportWriter;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DefaultDingtalkDocumentExportWorkerBeanTests {
    @Test
    void springCanCreateWorkerBeanWithProductionConstructor() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(DingtalkClient.class, FakeDingtalkClient::new);
            context.registerBean(DocxToMarkdownConverter.class,
                    () -> (docxFile, documentOutputDirectory, docName, dentryUuid) -> null);
            context.registerBean(LocalExportWriter.class, DefaultLocalExportWriter::new);
            context.registerBean(DingtalkExportProperties.class, DingtalkExportProperties::new);
            context.registerBean(DefaultDingtalkDocumentExportWorker.class);

            context.refresh();

            assertThat(context.getBean(DingtalkDocumentExportWorker.class))
                    .isInstanceOf(DefaultDingtalkDocumentExportWorker.class);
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

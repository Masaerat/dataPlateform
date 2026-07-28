package com.example.dataplatform.service.export;

import com.example.dataplatform.entity.DingtalkExportDocument;
import com.example.dataplatform.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.service.dingtalk.DingtalkClient;
import com.example.dataplatform.service.dingtalk.model.DingtalkExportSubmitResult;
import com.example.dataplatform.service.dingtalk.model.DingtalkExportTaskResult;
import com.example.dataplatform.service.dingtalk.model.DingtalkNode;
import com.example.dataplatform.service.dingtalk.model.DingtalkNodePage;
import com.example.dataplatform.service.dingtalk.model.DingtalkWorkspace;
import com.example.dataplatform.service.export.impl.DefaultDingtalkDocumentExportWorker;
import com.example.dataplatform.service.export.impl.DefaultLocalExportWriter;
import com.example.dataplatform.service.export.model.MarkdownConversionResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DingtalkDocumentExportWorkerTests {
    @TempDir
    Path tempDir;

    @Test
    void exportsSingleDocumentToSuccess() throws Exception {
        DingtalkExportDocument document = new DingtalkExportDocument();
        document.setId(1L);
        document.setJobId("exp_001");
        document.setDentryUuid("doc-1");
        document.setDocName("文档A");
        document.setSourcePathJson("[\"版本资料\",\"文档A\"]");
        document.setStatus(DingtalkExportDocumentStatus.PENDING);

        DingtalkDocumentExportWorker worker = new DefaultDingtalkDocumentExportWorker(
                new FakeDingtalkClient(),
                (docxFile, documentOutputDirectory, docName, dentryUuid) -> new MarkdownConversionResult("# 文档A\n", 0, List.of()),
                new DefaultLocalExportWriter(),
                Duration.ofMillis(1),
                Duration.ofMillis(50)
        );

        DingtalkExportDocument result = worker.exportDocument("operator-1", document, tempDir);

        assertThat(result.getStatus()).isEqualTo(DingtalkExportDocumentStatus.SUCCESS);
        assertThat(result.getDingtalkTaskId()).isEqualTo("task-1");
        assertThat(Files.exists(Path.of(result.getLocalPath()).resolve("README.md"))).isTrue();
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
        public DingtalkExportSubmitResult submitDocxExport(String operatorId, String dentryUuid) {
            return new DingtalkExportSubmitResult("task-1", null);
        }

        @Override
        public DingtalkExportTaskResult queryExportTask(String operatorId, String taskId) {
            return new DingtalkExportTaskResult("success", "https://example.test/docx", null);
        }

        @Override
        public void downloadFile(String downloadUrl, Path targetFile) {
            try {
                Files.write(targetFile, new byte[]{'P', 'K', 3, 4});
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }
    }
}

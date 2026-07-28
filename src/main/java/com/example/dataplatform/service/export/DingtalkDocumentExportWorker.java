package com.example.dataplatform.service.export;

import com.example.dataplatform.entity.DingtalkExportDocument;

import java.nio.file.Path;

public interface DingtalkDocumentExportWorker {
    DingtalkExportDocument exportDocument(String operatorId, DingtalkExportDocument document, Path jobOutputRoot);
}

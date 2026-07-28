package com.example.dataplatform.service.export;

import com.example.dataplatform.service.export.model.MarkdownConversionResult;

import java.nio.file.Path;
import java.util.List;

public interface LocalExportWriter {
    Path resolveDocumentDirectory(Path jobOutputRoot, List<String> sourcePath);

    void writeDocument(Path documentDirectory, String docName, String dentryUuid, MarkdownConversionResult result);
}

package com.example.dataplatform.service.export;

import com.example.dataplatform.service.export.model.MarkdownConversionResult;

import java.nio.file.Path;

public interface DocxToMarkdownConverter {
    MarkdownConversionResult convert(Path docxFile, Path documentOutputDirectory, String docName, String dentryUuid);
}

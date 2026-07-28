package com.example.dataplatform.service.export;

import com.example.dataplatform.service.export.model.CollectedDingtalkDocument;
import com.example.dataplatform.service.export.model.ResolvedWikiFolder;

import java.util.List;

public interface DingtalkDocumentCollector {
    List<CollectedDingtalkDocument> collect(String operatorId, ResolvedWikiFolder folder, boolean includeSubfolders);
}

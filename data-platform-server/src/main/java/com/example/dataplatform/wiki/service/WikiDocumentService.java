package com.example.dataplatform.wiki.service;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.wiki.domain.SyncJobStatus;
import com.example.dataplatform.wiki.api.dto.DocumentResponse;
import com.example.dataplatform.wiki.api.dto.DocumentSearchResponse;
import com.example.dataplatform.wiki.api.dto.ReplaceManualTagsRequest;
import com.example.dataplatform.wiki.api.dto.SyncJobResponse;
import com.example.dataplatform.wiki.api.dto.SyncRequest;
import com.example.dataplatform.wiki.api.dto.TagResponse;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class WikiDocumentService {
    public SyncJobResponse triggerDingTalkSync(SyncRequest request) {
        return new SyncJobResponse("job-preview", SyncJobStatus.PENDING, 0, 0, 0);
    }

    public SyncJobResponse getSyncJob(String jobId) {
        return new SyncJobResponse(jobId, SyncJobStatus.PENDING, 0, 0, 0);
    }

    public List<TagResponse> listTags() {
        return List.of();
    }

    public DocumentSearchResponse searchDocuments(List<String> tags) {
        return new DocumentSearchResponse(List.of());
    }

    public DocumentResponse getDocument(Long docId) {
        throw new BusinessException(ErrorCode.DOCUMENT_NOT_FOUND, "Document not found");
    }

    public String getDocumentContent(Long docId) {
        throw new BusinessException(ErrorCode.DOCUMENT_NOT_FOUND, "Document not found");
    }

    public DocumentResponse replaceManualTags(Long docId, ReplaceManualTagsRequest request) {
        throw new BusinessException(ErrorCode.DOCUMENT_NOT_FOUND, "Document not found");
    }
}

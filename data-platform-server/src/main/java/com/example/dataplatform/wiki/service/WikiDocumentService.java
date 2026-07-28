package com.example.dataplatform.wiki.service;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.wiki.domain.SyncJobStatus;
import jakarta.validation.constraints.NotBlank;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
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

    public record SyncRequest(
            @NotBlank String operatorId,
            @NotBlank String workspaceName,
            List<String> folderPath,
            Boolean includeSubfolders
    ) {
    }

    public record SyncJobResponse(
            String jobId,
            SyncJobStatus status,
            int totalDocs,
            int exportedDocs,
            int failedDocs
    ) {
    }

    public record TagResponse(Long tagId, String name, long documentCount) {
    }

    public record DocumentSearchResponse(List<DocumentResponse> items) {
    }

    public record DocumentResponse(
            Long docId,
            String title,
            String workspaceName,
            List<String> dingTalkPath,
            List<String> tags,
            String contentUrl,
            OffsetDateTime updatedAt
    ) {
    }

    public record ReplaceManualTagsRequest(List<@NotBlank String> tags) {
    }
}

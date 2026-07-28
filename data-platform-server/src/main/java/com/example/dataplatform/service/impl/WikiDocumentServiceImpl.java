package com.example.dataplatform.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.dto.ReplaceManualTagsDTO;
import com.example.dataplatform.dto.SyncDTO;
import com.example.dataplatform.enums.SyncJobStatus;
import com.example.dataplatform.service.WikiDocumentService;
import com.example.dataplatform.vo.DocumentSearchVO;
import com.example.dataplatform.vo.DocumentVO;
import com.example.dataplatform.vo.SyncJobVO;
import com.example.dataplatform.vo.TagVO;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class WikiDocumentServiceImpl implements WikiDocumentService {
    @Override
    public SyncJobVO triggerDingTalkSync(SyncDTO request) {
        return new SyncJobVO("job-preview", SyncJobStatus.PENDING, 0, 0, 0);
    }

    @Override
    public SyncJobVO getSyncJob(String jobId) {
        return new SyncJobVO(jobId, SyncJobStatus.PENDING, 0, 0, 0);
    }

    @Override
    public List<TagVO> listTags() {
        return List.of();
    }

    @Override
    public DocumentSearchVO searchDocuments(List<String> tags) {
        return new DocumentSearchVO(List.of());
    }

    @Override
    public DocumentVO getDocument(Long docId) {
        throw new BusinessException(ErrorCode.DOCUMENT_NOT_FOUND, "Document not found");
    }

    @Override
    public String getDocumentContent(Long docId) {
        throw new BusinessException(ErrorCode.DOCUMENT_NOT_FOUND, "Document not found");
    }

    @Override
    public DocumentVO replaceManualTags(Long docId, ReplaceManualTagsDTO request) {
        throw new BusinessException(ErrorCode.DOCUMENT_NOT_FOUND, "Document not found");
    }
}

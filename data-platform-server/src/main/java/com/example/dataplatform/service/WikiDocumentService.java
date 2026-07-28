package com.example.dataplatform.service;

import com.example.dataplatform.dto.ReplaceManualTagsDTO;
import com.example.dataplatform.dto.SyncDTO;
import com.example.dataplatform.vo.DocumentSearchVO;
import com.example.dataplatform.vo.DocumentVO;
import com.example.dataplatform.vo.SyncJobVO;
import com.example.dataplatform.vo.TagVO;

import java.util.List;

public interface WikiDocumentService {
    SyncJobVO triggerDingTalkSync(SyncDTO request);

    SyncJobVO getSyncJob(String jobId);

    List<TagVO> listTags();

    DocumentSearchVO searchDocuments(List<String> tags);

    DocumentVO getDocument(Long docId);

    String getDocumentContent(Long docId);

    DocumentVO replaceManualTags(Long docId, ReplaceManualTagsDTO request);
}

package com.example.dataplatform.service;

import com.example.dataplatform.dto.DingtalkMarkdownExportCreateRequest;
import com.example.dataplatform.vo.DingtalkMarkdownExportCreateResponse;
import com.example.dataplatform.vo.DingtalkMarkdownExportJobResponse;

public interface DingtalkMarkdownExportService {
    DingtalkMarkdownExportCreateResponse create(DingtalkMarkdownExportCreateRequest request);

    DingtalkMarkdownExportJobResponse get(String jobId);
}

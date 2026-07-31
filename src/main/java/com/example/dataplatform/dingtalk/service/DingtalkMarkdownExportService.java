package com.example.dataplatform.dingtalk.service;

import com.example.dataplatform.dingtalk.domain.dto.DingtalkMarkdownExportCreateRequest;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportCreateResponse;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportJobResponse;

/**
 * 钉钉知识库 Markdown 导出服务接口。
 */
public interface DingtalkMarkdownExportService {
    DingtalkMarkdownExportCreateResponse create(DingtalkMarkdownExportCreateRequest request);

    DingtalkMarkdownExportJobResponse get(String jobId);
}

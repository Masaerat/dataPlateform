package com.example.dataplatform.dingtalk.controller;

import com.example.dataplatform.dingtalk.domain.dto.DingtalkMarkdownExportCreateRequest;
import com.example.dataplatform.dingtalk.service.DingtalkMarkdownExportService;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportCreateResponse;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportJobResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/dingtalk/markdown-exports")
public class DingtalkMarkdownExportController {
    private final DingtalkMarkdownExportService exportService;

    public DingtalkMarkdownExportController(DingtalkMarkdownExportService exportService) {
        this.exportService = exportService;
    }

    @PostMapping
    public DingtalkMarkdownExportCreateResponse create(@Valid @RequestBody DingtalkMarkdownExportCreateRequest request) {
        return exportService.create(request);
    }

    @GetMapping("/{jobId}")
    public DingtalkMarkdownExportJobResponse get(@PathVariable String jobId) {
        return exportService.get(jobId);
    }
}

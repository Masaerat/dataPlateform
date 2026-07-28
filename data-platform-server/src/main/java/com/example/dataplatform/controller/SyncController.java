package com.example.dataplatform.controller;

import com.example.dataplatform.dto.SyncDTO;
import com.example.dataplatform.service.WikiDocumentService;
import com.example.dataplatform.vo.SyncJobVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/sync")
@Tag(name = "Sync Jobs", description = "DingTalk wiki sync job APIs")
public class SyncController {
    private final WikiDocumentService wikiDocumentService;

    public SyncController(WikiDocumentService wikiDocumentService) {
        this.wikiDocumentService = wikiDocumentService;
    }

    @PostMapping("/dingtalk/wiki/run")
    @Operation(summary = "Run DingTalk wiki sync")
    public SyncJobVO runDingTalkWikiSync(@Valid @RequestBody SyncDTO request) {
        return wikiDocumentService.triggerDingTalkSync(request);
    }

    @GetMapping("/jobs/{jobId}")
    @Operation(summary = "Get sync job status")
    public SyncJobVO getSyncJob(@PathVariable String jobId) {
        return wikiDocumentService.getSyncJob(jobId);
    }
}

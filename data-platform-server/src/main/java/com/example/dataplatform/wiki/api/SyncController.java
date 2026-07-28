package com.example.dataplatform.wiki.api;

import com.example.dataplatform.wiki.service.WikiDocumentService;
import com.example.dataplatform.wiki.service.WikiDocumentService.SyncJobResponse;
import com.example.dataplatform.wiki.service.WikiDocumentService.SyncRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/sync")
public class SyncController {
    private final WikiDocumentService wikiDocumentService;

    public SyncController(WikiDocumentService wikiDocumentService) {
        this.wikiDocumentService = wikiDocumentService;
    }

    @PostMapping("/dingtalk/wiki/run")
    public SyncJobResponse runDingTalkWikiSync(@Valid @RequestBody SyncRequest request) {
        return wikiDocumentService.triggerDingTalkSync(request);
    }

    @GetMapping("/jobs/{jobId}")
    public SyncJobResponse getSyncJob(@PathVariable String jobId) {
        return wikiDocumentService.getSyncJob(jobId);
    }
}

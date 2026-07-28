package com.example.dataplatform.wiki.api;

import com.example.dataplatform.wiki.api.dto.SyncJobResponse;
import com.example.dataplatform.wiki.api.dto.SyncRequest;
import com.example.dataplatform.wiki.service.WikiDocumentService;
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
@Tag(name = "同步任务", description = "钉钉知识库同步任务接口")
public class SyncController {
    private final WikiDocumentService wikiDocumentService;

    public SyncController(WikiDocumentService wikiDocumentService) {
        this.wikiDocumentService = wikiDocumentService;
    }

    @PostMapping("/dingtalk/wiki/run")
    @Operation(summary = "手动触发钉钉知识库同步", description = "创建一个同步任务，后续可通过任务 ID 查询状态。")
    public SyncJobResponse runDingTalkWikiSync(@Valid @RequestBody SyncRequest request) {
        return wikiDocumentService.triggerDingTalkSync(request);
    }

    @GetMapping("/jobs/{jobId}")
    @Operation(summary = "查询同步任务状态")
    public SyncJobResponse getSyncJob(@PathVariable String jobId) {
        return wikiDocumentService.getSyncJob(jobId);
    }
}

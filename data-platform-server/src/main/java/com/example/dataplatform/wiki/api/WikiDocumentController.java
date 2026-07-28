package com.example.dataplatform.wiki.api;

import com.example.dataplatform.wiki.api.dto.DocumentResponse;
import com.example.dataplatform.wiki.api.dto.DocumentSearchResponse;
import com.example.dataplatform.wiki.api.dto.ReplaceManualTagsRequest;
import com.example.dataplatform.wiki.api.dto.TagResponse;
import com.example.dataplatform.wiki.service.WikiDocumentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/wiki")
@Tag(name = "文档查询", description = "文档标签、检索、内容和人工标签维护接口")
public class WikiDocumentController {
    private final WikiDocumentService wikiDocumentService;

    public WikiDocumentController(WikiDocumentService wikiDocumentService) {
        this.wikiDocumentService = wikiDocumentService;
    }

    @GetMapping("/tags")
    @Operation(summary = "查询所有标签")
    public List<TagResponse> listTags() {
        return wikiDocumentService.listTags();
    }

    @GetMapping("/docs")
    @Operation(summary = "按标签查询文档", description = "一期默认按任意标签命中返回文档。")
    public DocumentSearchResponse searchDocuments(
            @Parameter(description = "标签列表，可重复传参或用逗号分隔", example = "AI应用,项目管理")
            @RequestParam(required = false) List<String> tags
    ) {
        return wikiDocumentService.searchDocuments(tags == null ? List.of() : tags);
    }

    @GetMapping("/docs/{docId}")
    @Operation(summary = "查询文档详情")
    public DocumentResponse getDocument(@PathVariable Long docId) {
        return wikiDocumentService.getDocument(docId);
    }

    @GetMapping(value = "/docs/{docId}/content", produces = MediaType.TEXT_MARKDOWN_VALUE)
    @Operation(summary = "读取文档 Markdown 内容")
    public String getDocumentContent(@PathVariable Long docId) {
        return wikiDocumentService.getDocumentContent(docId);
    }

    @PutMapping("/docs/{docId}/tags")
    @Operation(summary = "替换文档人工标签", description = "只替换 MANUAL 标签，不覆盖同步生成的 AUTO 标签。")
    public DocumentResponse replaceManualTags(
            @PathVariable Long docId,
            @Valid @RequestBody ReplaceManualTagsRequest request
    ) {
        return wikiDocumentService.replaceManualTags(docId, request);
    }
}

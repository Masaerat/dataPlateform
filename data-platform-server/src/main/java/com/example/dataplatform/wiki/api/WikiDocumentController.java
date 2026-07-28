package com.example.dataplatform.wiki.api;

import com.example.dataplatform.wiki.service.WikiDocumentService;
import com.example.dataplatform.wiki.service.WikiDocumentService.DocumentResponse;
import com.example.dataplatform.wiki.service.WikiDocumentService.DocumentSearchResponse;
import com.example.dataplatform.wiki.service.WikiDocumentService.ReplaceManualTagsRequest;
import com.example.dataplatform.wiki.service.WikiDocumentService.TagResponse;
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
public class WikiDocumentController {
    private final WikiDocumentService wikiDocumentService;

    public WikiDocumentController(WikiDocumentService wikiDocumentService) {
        this.wikiDocumentService = wikiDocumentService;
    }

    @GetMapping("/tags")
    public List<TagResponse> listTags() {
        return wikiDocumentService.listTags();
    }

    @GetMapping("/docs")
    public DocumentSearchResponse searchDocuments(@RequestParam(required = false) List<String> tags) {
        return wikiDocumentService.searchDocuments(tags == null ? List.of() : tags);
    }

    @GetMapping("/docs/{docId}")
    public DocumentResponse getDocument(@PathVariable Long docId) {
        return wikiDocumentService.getDocument(docId);
    }

    @GetMapping(value = "/docs/{docId}/content", produces = MediaType.TEXT_MARKDOWN_VALUE)
    public String getDocumentContent(@PathVariable Long docId) {
        return wikiDocumentService.getDocumentContent(docId);
    }

    @PutMapping("/docs/{docId}/tags")
    public DocumentResponse replaceManualTags(
            @PathVariable Long docId,
            @Valid @RequestBody ReplaceManualTagsRequest request
    ) {
        return wikiDocumentService.replaceManualTags(docId, request);
    }
}

package com.example.dataplatform.rag.domain.internal;

import java.util.List;
import java.util.Objects;

public record RagSegmentationResult(
        List<RagSegmentedDocument> documents,
        int inputDocuments,
        int segmentedDocuments,
        int sections,
        int blocks
) {
    public RagSegmentationResult {
        documents = documents == null ? List.of() : List.copyOf(documents);
        if (documents.stream().anyMatch(Objects::isNull)) {
            throw new NullPointerException("documents must not contain null elements");
        }
        if (inputDocuments < 0 || segmentedDocuments < 0 || sections < 0 || blocks < 0) {
            throw new IllegalArgumentException("Segmentation counts must not be negative");
        }
        if (segmentedDocuments != documents.size() || inputDocuments != segmentedDocuments) {
            throw new IllegalArgumentException("Document counts must match documents size");
        }
        int actualSections = documents.stream().mapToInt(document -> document.sections().size()).sum();
        int actualBlocks = documents.stream()
                .flatMap(document -> document.sections().stream())
                .mapToInt(section -> section.blocks().size())
                .sum();
        if (sections != actualSections || blocks != actualBlocks) {
            throw new IllegalArgumentException("Section and block counts must match documents");
        }
    }
}

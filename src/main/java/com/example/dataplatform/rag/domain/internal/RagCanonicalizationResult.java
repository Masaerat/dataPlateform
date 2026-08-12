package com.example.dataplatform.rag.domain.internal;

import java.util.List;

public record RagCanonicalizationResult(
        List<RagCanonicalDocument> documents,
        int inputOccurrences,
        int canonicalDocuments,
        int duplicateOccurrences
) {
    public RagCanonicalizationResult {
        documents = documents == null ? List.of() : List.copyOf(documents);
        if (inputOccurrences < 0 || canonicalDocuments < 0 || duplicateOccurrences < 0) {
            throw new IllegalArgumentException("Canonicalization counts must not be negative");
        }
        if (canonicalDocuments != documents.size()) {
            throw new IllegalArgumentException("canonicalDocuments must equal documents size");
        }
        if (duplicateOccurrences != inputOccurrences - canonicalDocuments) {
            throw new IllegalArgumentException("duplicateOccurrences must equal input minus canonical documents");
        }
    }
}

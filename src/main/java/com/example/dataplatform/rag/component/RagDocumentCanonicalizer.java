package com.example.dataplatform.rag.component;

import com.example.dataplatform.rag.domain.internal.RagCanonicalDocument;
import com.example.dataplatform.rag.domain.internal.RagCanonicalizationResult;
import com.example.dataplatform.rag.domain.internal.RagDocumentSource;
import com.example.dataplatform.rag.domain.internal.RagSourceDocument;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class RagDocumentCanonicalizer {
    private static final Comparator<RagDocumentSource> SOURCE_ORDER = Comparator
            .comparing(RagDocumentSource::reference)
            .thenComparingInt(RagDocumentSource::referenceDepth)
            .thenComparing(RagDocumentSource::workspaceKey)
            .thenComparing(RagDocumentSource::relativePath)
            .thenComparing(RagDocumentSource::dentryUuid)
            .thenComparing(RagDocumentSource::workspaceName)
            .thenComparing(RagDocumentSource::docName)
            .thenComparing(source -> nullSafe(source.parentDentryUuid()))
            .thenComparing(source -> String.join("\u0000", source.sourceWarnings()))
            .thenComparing(source -> source.sourceDirectory().toString())
            .thenComparing(RagDocumentSource::originalContentHash);

    public RagCanonicalizationResult canonicalize(List<RagSourceDocument> sourceDocuments) {
        Objects.requireNonNull(sourceDocuments, "sourceDocuments must not be null");
        if (sourceDocuments.isEmpty()) {
            return new RagCanonicalizationResult(List.of(), 0, 0, 0);
        }

        Map<String, List<CanonicalGroup>> groupsByHash = new LinkedHashMap<>();
        for (RagSourceDocument sourceDocument : sourceDocuments) {
            Objects.requireNonNull(sourceDocument, "sourceDocuments must not contain null elements");
            String normalizedMarkdown = normalize(sourceDocument.markdown());
            String contentHash = sha256(normalizedMarkdown);
            List<CanonicalGroup> hashGroups = groupsByHash.computeIfAbsent(contentHash,
                    ignored -> new ArrayList<>());
            CanonicalGroup group = hashGroups.stream()
                    .filter(candidate -> candidate.normalizedMarkdown().equals(normalizedMarkdown))
                    .findFirst()
                    .orElseGet(() -> {
                        CanonicalGroup created = new CanonicalGroup(contentHash, normalizedMarkdown,
                                new ArrayList<>());
                        hashGroups.add(created);
                        return created;
                    });
            group.sources().add(toSource(sourceDocument));
        }

        List<RagCanonicalDocument> documents = groupsByHash.values().stream()
                .flatMap(List::stream)
                .map(this::toCanonicalDocument)
                .sorted(Comparator.comparing(RagCanonicalDocument::contentHash)
                        .thenComparing(RagCanonicalDocument::normalizedMarkdown))
                .toList();
        return new RagCanonicalizationResult(
                documents,
                sourceDocuments.size(),
                documents.size(),
                sourceDocuments.size() - documents.size()
        );
    }

    private RagCanonicalDocument toCanonicalDocument(CanonicalGroup group) {
        List<RagDocumentSource> sources = new ArrayList<>(new LinkedHashSet<>(
                group.sources().stream().sorted(SOURCE_ORDER).toList()
        ));
        return new RagCanonicalDocument(
                group.contentHash(),
                group.normalizedMarkdown(),
                group.contentHash(),
                sources.getFirst(),
                sources
        );
    }

    private RagDocumentSource toSource(RagSourceDocument source) {
        return new RagDocumentSource(
                source.workspaceKey(),
                source.workspaceName(),
                source.dentryUuid(),
                source.docName(),
                source.relativePath(),
                source.reference(),
                source.parentDentryUuid(),
                source.referenceDepth(),
                source.sourceWarnings(),
                source.sourceDirectory(),
                source.contentHash()
        );
    }

    private String normalize(String markdown) {
        String normalized = markdown.startsWith("\uFEFF") ? markdown.substring(1) : markdown;
        return normalized.replace("\r\n", "\n").replace('\r', '\n');
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private record CanonicalGroup(
            String contentHash,
            String normalizedMarkdown,
            List<RagDocumentSource> sources
    ) {
    }
}

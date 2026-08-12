package com.example.dataplatform.rag.component;

import com.example.dataplatform.rag.domain.internal.RagCanonicalDocument;
import com.example.dataplatform.rag.domain.internal.RagCanonicalizationResult;
import com.example.dataplatform.rag.domain.internal.RagDocumentSource;
import com.example.dataplatform.rag.domain.internal.RagSourceDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RagDocumentCanonicalizerTests {
    @TempDir
    Path tempDirectory;

    private final RagDocumentCanonicalizer canonicalizer = new RagDocumentCanonicalizer();

    @Test
    void returnsEmptyResultForEmptyInput() {
        RagCanonicalizationResult result = canonicalizer.canonicalize(List.of());

        assertThat(result.documents()).isEmpty();
        assertThat(result.inputOccurrences()).isZero();
        assertThat(result.canonicalDocuments()).isZero();
        assertThat(result.duplicateOccurrences()).isZero();
    }

    @Test
    void normalizesBomAndLineEndingsBeforeExactDeduplication() {
        RagSourceDocument windows = document("workspace-b", "uuid-b", "B", "B.md",
                false, null, 0, "\uFEFF# Title\r\n\rBody\r\n");
        RagSourceDocument unix = document("workspace-a", "uuid-a", "A", "A.md",
                false, null, 0, "# Title\n\nBody\n");

        RagCanonicalizationResult result = canonicalizer.canonicalize(List.of(windows, unix));

        assertThat(result.canonicalDocuments()).isEqualTo(1);
        assertThat(result.duplicateOccurrences()).isEqualTo(1);
        RagCanonicalDocument canonical = result.documents().getFirst();
        assertThat(canonical.normalizedMarkdown()).isEqualTo("# Title\n\nBody\n");
        assertThat(canonical.contentHash()).isEqualTo(sha256(canonical.normalizedMarkdown()));
        assertThat(canonical.documentId()).isEqualTo(canonical.contentHash());
        assertThat(canonical.sources()).extracting(RagDocumentSource::dentryUuid)
                .containsExactly("uuid-a", "uuid-b");
    }

    @Test
    void mergesSameContentAcrossSameAndDifferentUuidsButKeepsEveryDistinctSource() {
        String markdown = "shared";
        List<RagSourceDocument> documents = List.of(
                document("workspace", "same", "Top", "Top.md", false, null, 0, markdown),
                document("workspace", "same", "Reference", "Other/references/Top", true,
                        "other", 1, markdown),
                document("workspace", "different", "Copy", "Copy.md", false, null, 0, markdown)
        );

        RagCanonicalizationResult result = canonicalizer.canonicalize(documents);

        assertThat(result.inputOccurrences()).isEqualTo(3);
        assertThat(result.canonicalDocuments()).isEqualTo(1);
        assertThat(result.duplicateOccurrences()).isEqualTo(2);
        assertThat(result.documents().getFirst().sources()).hasSize(3);
    }

    @Test
    void doesNotMergeSameUuidWhenNormalizedContentDiffers() {
        RagSourceDocument first = document("workspace", "same", "Version 1", "V1.md",
                false, null, 0, "version 1");
        RagSourceDocument second = document("workspace", "same", "Version 2", "V2.md",
                false, null, 0, "version 2");

        RagCanonicalizationResult result = canonicalizer.canonicalize(List.of(first, second));

        assertThat(result.canonicalDocuments()).isEqualTo(2);
        assertThat(result.duplicateOccurrences()).isZero();
    }

    @Test
    void doesNotMergeSimilarButNonidenticalContent() {
        RagSourceDocument first = document("workspace", "one", "One", "One.md",
                false, null, 0, "Release version 1.0");
        RagSourceDocument second = document("workspace", "two", "Two", "Two.md",
                false, null, 0, "Release version 1.1");

        RagCanonicalizationResult result = canonicalizer.canonicalize(List.of(first, second));

        assertThat(result.documents()).hasSize(2);
    }

    @Test
    void choosesTopLevelSourceBeforeReferences() {
        RagSourceDocument deepReference = document("workspace-a", "deep", "Deep", "A/references/B/references/C",
                true, "parent", 2, "same");
        RagSourceDocument shallowReference = document("workspace-a", "shallow", "Shallow", "A/references/B",
                true, "top", 1, "same");
        RagSourceDocument topLevel = document("workspace-z", "top", "Top", "Top.md",
                false, null, 0, "same");

        RagCanonicalDocument result = canonicalizer.canonicalize(
                List.of(deepReference, shallowReference, topLevel)).documents().getFirst();

        assertThat(result.primarySource().dentryUuid()).isEqualTo("top");
        assertThat(result.sources()).extracting(RagDocumentSource::dentryUuid)
                .containsExactly("top", "shallow", "deep");
    }

    @Test
    void choosesShallowestThenLexicalReferenceWhenNoTopLevelSourceExists() {
        RagSourceDocument workspaceB = document("workspace-b", "b", "B", "A/references/B",
                true, "parent", 1, "same");
        RagSourceDocument workspaceAPathZ = document("workspace-a", "z", "Z", "Z/references/Doc",
                true, "parent", 1, "same");
        RagSourceDocument workspaceAPathA = document("workspace-a", "a", "A", "A/references/Doc",
                true, "parent", 1, "same");
        RagSourceDocument deep = document("workspace-a", "deep", "Deep", "A/references/Doc/references/Deep",
                true, "a", 2, "same");

        RagCanonicalDocument result = canonicalizer.canonicalize(
                List.of(workspaceB, workspaceAPathZ, deep, workspaceAPathA)).documents().getFirst();

        assertThat(result.primarySource().dentryUuid()).isEqualTo("a");
    }

    @Test
    void producesSameResultForDifferentInputOrders() {
        List<RagSourceDocument> documents = new ArrayList<>(List.of(
                document("workspace-b", "same", "B", "B.md", false, null, 0, "same"),
                document("workspace-a", "same", "A", "A.md", false, null, 0, "same"),
                document("workspace-c", "unique", "Unique", "Unique.md", false, null, 0, "unique")
        ));
        RagCanonicalizationResult first = canonicalizer.canonicalize(documents);
        Collections.reverse(documents);

        RagCanonicalizationResult second = canonicalizer.canonicalize(documents);

        assertThat(second).isEqualTo(first);
    }

    @Test
    void preservesMarkdownStructuresExactlyApartFromApprovedNormalization() {
        String markdown = "# Title  \n\n"
                + "<span style=\"color:red\">text</span>\n\n"
                + "| A | B |\n|---|---|\n| 1 | 2 |\n\n"
                + "```java\nSystem.out.println(\"x\");\n```\n\n"
                + "![diagram](assets/image.png)\n";

        RagCanonicalDocument result = canonicalizer.canonicalize(List.of(
                document("workspace", "uuid", "Doc", "Doc.md", false, null, 0, markdown)
        )).documents().getFirst();

        assertThat(result.normalizedMarkdown()).isEqualTo(markdown);
    }

    @Test
    void removesOnlyOneLeadingBom() {
        String markdown = "\uFEFF\uFEFFcontent";

        RagCanonicalDocument result = canonicalizer.canonicalize(List.of(
                document("workspace", "uuid", "Doc", "Doc.md", false, null, 0, markdown)
        )).documents().getFirst();

        assertThat(result.normalizedMarkdown()).isEqualTo("\uFEFFcontent");
    }

    @Test
    void removesExactDuplicateSourceEntriesWithoutChangingOccurrenceStatistics() {
        RagSourceDocument source = document("workspace", "uuid", "Doc", "Doc.md",
                false, null, 0, "same");

        RagCanonicalizationResult result = canonicalizer.canonicalize(List.of(source, source));

        assertThat(result.inputOccurrences()).isEqualTo(2);
        assertThat(result.canonicalDocuments()).isEqualTo(1);
        assertThat(result.duplicateOccurrences()).isEqualTo(1);
        assertThat(result.documents().getFirst().sources()).hasSize(1);
    }

    @Test
    void returnsImmutableCollections() {
        RagCanonicalizationResult result = canonicalizer.canonicalize(List.of(
                document("workspace", "uuid", "Doc", "Doc.md", false, null, 0, "content")
        ));

        assertThatThrownBy(() -> result.documents().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.documents().getFirst().sources().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.documents().getFirst().primarySource().sourceWarnings().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsNullInputAndNullElements() {
        assertThatThrownBy(() -> canonicalizer.canonicalize(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("sourceDocuments must not be null");
        assertThatThrownBy(() -> canonicalizer.canonicalize(Collections.singletonList(null)))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("sourceDocuments must not contain null elements");
    }

    private RagSourceDocument document(String workspaceKey,
                                       String dentryUuid,
                                       String docName,
                                       String relativePath,
                                       boolean reference,
                                       String parentDentryUuid,
                                       int referenceDepth) {
        return document(workspaceKey, dentryUuid, docName, relativePath, reference,
                parentDentryUuid, referenceDepth, "content");
    }

    private RagSourceDocument document(String workspaceKey,
                                       String dentryUuid,
                                       String docName,
                                       String relativePath,
                                       boolean reference,
                                       String parentDentryUuid,
                                       int referenceDepth,
                                       String markdown) {
        return new RagSourceDocument(
                workspaceKey,
                "Workspace " + workspaceKey,
                dentryUuid,
                docName,
                relativePath,
                markdown,
                sha256(markdown),
                reference,
                parentDentryUuid,
                referenceDepth,
                List.of("warning"),
                tempDirectory.resolve(workspaceKey).resolve(relativePath)
        );
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}

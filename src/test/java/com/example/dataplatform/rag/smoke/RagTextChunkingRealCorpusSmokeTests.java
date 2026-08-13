package com.example.dataplatform.rag.smoke;

import com.example.dataplatform.config.RagTokenizationProperties;
import com.example.dataplatform.rag.component.BgeM3TokenCounter;
import com.example.dataplatform.rag.component.RagDocumentCanonicalizer;
import com.example.dataplatform.rag.component.RagMarkdownSegmenter;
import com.example.dataplatform.rag.component.RagSnapshotReader;
import com.example.dataplatform.rag.component.RagTextChunker;
import com.example.dataplatform.rag.domain.internal.RagChunkingOptions;
import com.example.dataplatform.rag.domain.internal.RagMarkdownBlock;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class RagTextChunkingRealCorpusSmokeTests {
    @Test
    @EnabledIfSystemProperty(named = "rag.snapshot.root", matches = ".+")
    @EnabledIfSystemProperty(named = "rag.tokenization.tokenizer-path", matches = ".+")
    void chunksConfiguredSnapshotWithinBgeM3LimitsAndReportsCoverage() {
        Path root = Path.of(System.getProperty("rag.snapshot.root")).toAbsolutePath().normalize();
        RagTokenizationProperties properties = new RagTokenizationProperties();
        properties.setTokenizerPath(Path.of(System.getProperty("rag.tokenization.tokenizer-path")));

        var scanResult = new RagSnapshotReader(new ObjectMapper()).scan(root);
        var canonicalResult = new RagDocumentCanonicalizer().canonicalize(scanResult.documents());
        var segmentationResult = new RagMarkdownSegmenter().segment(canonicalResult.documents());
        try (BgeM3TokenCounter tokenCounter = new BgeM3TokenCounter(properties)) {
            var result = new RagTextChunker(tokenCounter, RagChunkingOptions.defaults())
                    .chunk(segmentationResult);
            int[] tokenCounts = result.chunks().stream().mapToInt(RagTextChunk::tokenCount).sorted().toArray();
            int p50 = percentile(tokenCounts, 0.50);
            int p95 = percentile(tokenCounts, 0.95);
            int max = tokenCounts.length == 0 ? 0 : tokenCounts[tokenCounts.length - 1];
            var oversizedByType = result.oversizedBlocks().stream()
                    .collect(Collectors.groupingBy(block -> block.blockType(), Collectors.counting()));
            var fragmentsByStrategy = result.chunks().stream()
                    .flatMap(chunk -> chunk.blockFragments().stream())
                    .collect(Collectors.groupingBy(fragment -> fragment.splitStrategy(), Collectors.counting()));
            var failuresByReason = result.splitFailures().stream()
                    .collect(Collectors.groupingBy(failure -> failure.reason(), Collectors.counting()));

            System.out.printf("RAG chunking smoke: documents=%d, chunks=%d, tokens[p50=%d,p95=%d,max=%d], oversized=%d, oversizedByType=%s, fragments=%d, fragmentsByStrategy=%s, splitFailures=%d, failuresByReason=%s%n",
                    result.chunkedDocuments(), result.chunks().size(), p50, p95, max,
                    result.oversizedBlocks().size(), oversizedByType,
                    result.chunks().stream().mapToInt(chunk -> chunk.blockFragments().size()).sum(),
                    fragmentsByStrategy, result.splitFailures().size(), failuresByReason);

            assertThat(result.inputDocuments()).isEqualTo(378);
            assertThat(result.chunks()).isNotEmpty();
            assertThat(result.chunks()).allSatisfy(chunk -> {
                assertThat(chunk.tokenCount()).isLessThanOrEqualTo(RagChunkingOptions.DEFAULT_MAX_TOKENS);
                assertThat(chunk.overlapTokenCount()).isLessThanOrEqualTo(
                        RagChunkingOptions.DEFAULT_OVERLAP_TOKENS);
                chunk.blockFragments().forEach(fragment -> {
                    String documentMarkdown = segmentationResult.documents().stream()
                            .filter(document -> document.canonicalDocument().documentId()
                                    .equals(chunk.documentId()))
                            .findFirst().orElseThrow().canonicalDocument().normalizedMarkdown();
                    assertThat(fragment.rawMarkdown()).isEqualTo(documentMarkdown.substring(
                            fragment.startOffset(), fragment.endOffset()));
                    assertThat(fragment.tokenCount()).isLessThanOrEqualTo(
                            RagChunkingOptions.DEFAULT_MAX_TOKENS);
                });
            });
            Set<String> splitStructuredBlockIds = result.chunks().stream()
                    .flatMap(chunk -> chunk.blockFragments().stream())
                    .map(fragment -> fragment.blockId())
                    .collect(Collectors.toSet());
            Set<String> failedStructuredBlockIds = result.splitFailures().stream()
                    .map(failure -> failure.blockId())
                    .collect(Collectors.toSet());
            assertThat(splitStructuredBlockIds).hasSize(57);
            assertThat(result.oversizedBlocks()).hasSize(1);
            assertThat(result.splitFailures()).hasSize(1);
            assertThat(result.oversizedBlocks()).extracting(block -> block.blockId())
                    .containsExactlyInAnyOrderElementsOf(failedStructuredBlockIds);
            assertThat(result.splitFailures()).allSatisfy(failure -> assertThat(failure.reason())
                    .isEqualTo(com.example.dataplatform.rag.domain.enums.RagBlockSplitFailureReason
                            .ATOMIC_PART_EXCEEDS_LIMIT));
            assertThat(splitStructuredBlockIds).doesNotContainAnyElementsOf(failedStructuredBlockIds);
            assertFragmentCoverage(segmentationResult, result);
            assertAllContentAccountedFor(segmentationResult, result);
        }
    }

    private void assertFragmentCoverage(
            com.example.dataplatform.rag.domain.internal.RagSegmentationResult segmentationResult,
            com.example.dataplatform.rag.domain.internal.RagChunkingResult result) {
        Map<String, RagMarkdownBlock> blocksById = segmentationResult.documents().stream()
                .flatMap(document -> document.sections().stream())
                .flatMap(section -> section.blocks().stream())
                .collect(Collectors.toMap(RagMarkdownBlock::blockId, Function.identity()));
        var fragmentsByBlock = result.chunks().stream()
                .flatMap(chunk -> chunk.blockFragments().stream())
                .collect(Collectors.groupingBy(fragment -> fragment.blockId()));

        fragmentsByBlock.forEach((blockId, fragments) -> {
            RagMarkdownBlock block = blocksById.get(blockId);
            var ordered = fragments.stream()
                    .sorted(Comparator.comparingInt(fragment -> fragment.fragmentIndex()))
                    .toList();
            assertThat(ordered).hasSize(ordered.getFirst().fragmentCount());
            assertThat(ordered.getFirst().startOffset()).isEqualTo(block.startOffset());
            assertThat(ordered.getLast().endOffset()).isEqualTo(block.endOffset());
            for (int index = 0; index < ordered.size(); index++) {
                assertThat(ordered.get(index).fragmentIndex()).isEqualTo(index);
                assertThat(ordered.get(index).fragmentCount()).isEqualTo(ordered.size());
                if (index > 0) {
                    assertThat(ordered.get(index).startOffset())
                            .isEqualTo(ordered.get(index - 1).endOffset());
                }
            }
            assertThat(ordered.stream().map(fragment -> fragment.rawMarkdown())
                    .reduce("", String::concat)).isEqualTo(block.rawMarkdown());
        });
    }

    private void assertAllContentAccountedFor(
            com.example.dataplatform.rag.domain.internal.RagSegmentationResult segmentationResult,
            com.example.dataplatform.rag.domain.internal.RagChunkingResult result) {
        Set<String> expected = segmentationResult.documents().stream()
                .flatMap(document -> document.sections().stream())
                .flatMap(section -> section.blocks().stream())
                .filter(block -> !block.rawMarkdown().isBlank())
                .map(RagMarkdownBlock::blockId)
                .collect(Collectors.toSet());
        Set<String> actual = result.chunks().stream()
                .flatMap(chunk -> chunk.blockIds().stream())
                .collect(Collectors.toSet());
        actual.addAll(result.oversizedBlocks().stream().map(block -> block.blockId()).toList());
        assertThat(actual).containsAll(expected);
    }

    private int percentile(int[] sortedValues, double percentile) {
        if (sortedValues.length == 0) {
            return 0;
        }
        int index = (int) Math.ceil(percentile * sortedValues.length) - 1;
        return sortedValues[Math.max(0, Math.min(index, sortedValues.length - 1))];
    }
}

package com.example.dataplatform.rag.component;

import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.internal.RagCanonicalDocument;
import com.example.dataplatform.rag.domain.internal.RagBlockFragment;
import com.example.dataplatform.rag.domain.internal.RagBlockSplitFailure;
import com.example.dataplatform.rag.domain.internal.RagBlockSplitResult;
import com.example.dataplatform.rag.domain.internal.RagChunkingOptions;
import com.example.dataplatform.rag.domain.internal.RagChunkingResult;
import com.example.dataplatform.rag.domain.internal.RagMarkdownBlock;
import com.example.dataplatform.rag.domain.internal.RagMarkdownSection;
import com.example.dataplatform.rag.domain.internal.RagOversizedBlock;
import com.example.dataplatform.rag.domain.internal.RagSegmentationResult;
import com.example.dataplatform.rag.domain.internal.RagSegmentedDocument;
import com.example.dataplatform.rag.domain.internal.RagTextChunk;
import com.example.dataplatform.rag.domain.internal.RagTokenCount;
import com.example.dataplatform.rag.component.splitter.RagStructuredBlockSplitter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class RagTextChunker {
    private final RagTokenCounter tokenCounter;
    private final RagChunkingOptions options;
    private final RagStructuredBlockSplitter structuredBlockSplitter;

    public RagTextChunker(RagTokenCounter tokenCounter) {
        this(tokenCounter, RagChunkingOptions.defaults());
    }

    public RagTextChunker(RagTokenCounter tokenCounter, RagChunkingOptions options) {
        this.tokenCounter = Objects.requireNonNull(tokenCounter, "tokenCounter must not be null");
        this.options = Objects.requireNonNull(options, "options must not be null");
        this.structuredBlockSplitter = new RagStructuredBlockSplitter(tokenCounter);
    }

    public RagChunkingResult chunk(RagSegmentationResult segmentationResult) {
        Objects.requireNonNull(segmentationResult, "segmentationResult must not be null");
        List<RagTextChunk> chunks = new ArrayList<>();
        List<RagOversizedBlock> oversizedBlocks = new ArrayList<>();
        List<RagBlockSplitFailure> splitFailures = new ArrayList<>();

        for (RagSegmentedDocument document : segmentationResult.documents()) {
            chunkDocument(document, chunks, oversizedBlocks, splitFailures);
        }

        int chunkedDocuments = (int) chunks.stream()
                .map(RagTextChunk::documentId)
                .distinct()
                .count();
        return new RagChunkingResult(
                chunks,
                oversizedBlocks,
                splitFailures,
                segmentationResult.segmentedDocuments(),
                chunkedDocuments,
                segmentationResult.sections(),
                segmentationResult.blocks()
        );
    }

    private void chunkDocument(RagSegmentedDocument document,
                               List<RagTextChunk> chunks,
                               List<RagOversizedBlock> oversizedBlocks,
                               List<RagBlockSplitFailure> splitFailures) {
        int chunkIndex = 0;
        for (RagMarkdownSection section : document.sections()) {
            SectionPlan plan = planSection(document.canonicalDocument(), section, oversizedBlocks, splitFailures);
            List<BaseGroup> baseGroups = plan.baseGroups();
            for (int groupIndex = 0; groupIndex < baseGroups.size(); groupIndex++) {
                BaseGroup baseGroup = baseGroups.get(groupIndex);
                List<BlockUnit> overlap = groupIndex == 0 || !baseGroup.overlapWithPrevious()
                        ? List.of()
                        : selectOverlap(plan.titleContext(), baseGroups.get(groupIndex - 1).units(), baseGroup.units());
                List<BlockUnit> finalUnits = new ArrayList<>(overlap.size() + baseGroup.units().size());
                finalUnits.addAll(overlap);
                finalUnits.addAll(baseGroup.units());
                chunks.add(toChunk(document.canonicalDocument(), section, chunkIndex++,
                        plan.titleContext(), finalUnits, overlap));
            }
        }
    }

    private SectionPlan planSection(RagCanonicalDocument document,
                                    RagMarkdownSection section,
                                    List<RagOversizedBlock> oversizedBlocks,
                                    List<RagBlockSplitFailure> splitFailures) {
        String titleContext = titleContext(document, section);
        List<BlockUnit> units = contentUnits(section.blocks());
        List<BaseGroup> groups = new ArrayList<>();
        List<BlockUnit> current = new ArrayList<>();
        int currentTokens = 0;
        boolean overlapWithPrevious = false;

        for (BlockUnit originalUnit : units) {
            BlockUnit unit = originalUnit;
            int unitTokens = count(titleContext + unit.rawMarkdown());
            if (unitTokens > options.maxTokens() && unit.blocks().size() > 1) {
                unit = unit.withoutLeadingBlankBlocks();
                unitTokens = count(titleContext + unit.rawMarkdown());
            }
            if (unitTokens > options.maxTokens()) {
                if (!current.isEmpty()) {
                    groups.add(new BaseGroup(current, overlapWithPrevious));
                    current.clear();
                    currentTokens = 0;
                }
                RagMarkdownBlock block = unit.contentBlock();
                RagBlockSplitResult splitResult = structuredBlockSplitter.split(
                        document.documentId(), section.sectionId(), titleContext, block, options.maxTokens());
                if (splitResult.successful()) {
                    for (RagBlockFragment fragment : splitResult.fragments()) {
                        groups.add(new BaseGroup(List.of(BlockUnit.fragment(block, fragment)), false));
                    }
                    overlapWithPrevious = false;
                    continue;
                }
                oversizedBlocks.add(new RagOversizedBlock(
                        document.documentId(),
                        section.sectionId(),
                        section.sectionIndex(),
                        block.blockId(),
                        block.type(),
                        section.headingPath(),
                        block.startOffset(),
                        block.endOffset(),
                        block.rawMarkdown(),
                        unitTokens,
                        options.maxTokens()
                ));
                splitFailures.add(splitResult.failure());
                overlapWithPrevious = false;
                continue;
            }

            if (!current.isEmpty() && currentTokens >= options.targetTokens()) {
                groups.add(new BaseGroup(current, overlapWithPrevious));
                current.clear();
                currentTokens = 0;
                overlapWithPrevious = true;
            }
            if (!current.isEmpty()) {
                int candidateTokens = count(titleContext + rawMarkdown(current) + unit.rawMarkdown());
                if (candidateTokens > options.maxTokens()) {
                    groups.add(new BaseGroup(current, overlapWithPrevious));
                    current.clear();
                    overlapWithPrevious = true;
                }
            }
            current.add(unit);
            currentTokens = count(titleContext + rawMarkdown(current));
        }
        if (!current.isEmpty()) {
            groups.add(new BaseGroup(current, overlapWithPrevious));
        }
        return new SectionPlan(titleContext, List.copyOf(groups));
    }

    private List<BlockUnit> contentUnits(List<RagMarkdownBlock> blocks) {
        List<BlockUnit> units = new ArrayList<>();
        List<RagMarkdownBlock> leadingBlankBlocks = new ArrayList<>();
        for (RagMarkdownBlock block : blocks) {
            if (block.rawMarkdown().isBlank()) {
                leadingBlankBlocks.add(block);
                continue;
            }
            List<RagMarkdownBlock> unitBlocks = new ArrayList<>(leadingBlankBlocks.size() + 1);
            unitBlocks.addAll(leadingBlankBlocks);
            unitBlocks.add(block);
            units.add(new BlockUnit(unitBlocks));
            leadingBlankBlocks.clear();
        }
        return List.copyOf(units);
    }

    private List<BlockUnit> selectOverlap(String titleContext,
                                          List<BlockUnit> previousGroup,
                                          List<BlockUnit> baseGroup) {
        if (options.overlapTokens() == 0) {
            return List.of();
        }
        List<BlockUnit> overlap = new ArrayList<>();
        for (int index = previousGroup.size() - 1; index >= 0; index--) {
            List<BlockUnit> candidateOverlap = new ArrayList<>();
            candidateOverlap.add(previousGroup.get(index));
            candidateOverlap.addAll(overlap);
            String overlapMarkdown = rawMarkdown(candidateOverlap);
            int overlapTokens = count(overlapMarkdown);
            if (overlapTokens > options.overlapTokens()) {
                break;
            }
            String finalText = titleContext + overlapMarkdown + rawMarkdown(baseGroup);
            if (count(finalText) > options.maxTokens()) {
                break;
            }
            overlap = candidateOverlap;
        }
        return List.copyOf(overlap);
    }

    private RagTextChunk toChunk(RagCanonicalDocument document,
                                 RagMarkdownSection section,
                                 int chunkIndex,
                                 String titleContext,
                                 List<BlockUnit> units,
                                 List<BlockUnit> overlap) {
        List<RagMarkdownBlock> blocks = flatten(units);
        List<RagMarkdownBlock> overlapBlocks = flatten(overlap);
        String rawMarkdown = units.stream().map(BlockUnit::rawMarkdown).reduce("", String::concat);
        String embeddingText = titleContext
                + units.stream().map(BlockUnit::embeddingMarkdown).reduce("", String::concat);
        int tokenCount = count(embeddingText);
        int overlapTokenCount = overlapBlocks.isEmpty()
                ? 0
                : count(overlapBlocks.stream()
                        .map(RagMarkdownBlock::rawMarkdown)
                        .reduce("", String::concat));
        if (tokenCount > options.maxTokens() || overlapTokenCount > options.overlapTokens()) {
            throw new IllegalStateException("Chunk token limits were violated");
        }
        List<String> blockIds = distinctBlockIds(blocks);
        List<String> overlapBlockIds = distinctBlockIds(overlapBlocks);
        int startOffset = units.getFirst().startOffset();
        int endOffset = units.getLast().endOffset();
        List<RagBlockFragment> blockFragments = units.stream()
                .map(BlockUnit::fragment)
                .filter(Objects::nonNull)
                .toList();
        return new RagTextChunk(
                stableId(document.documentId(), section.sectionId(), chunkIndex, blockIds),
                document.documentId(),
                chunkIndex,
                section.sectionId(),
                section.sectionIndex(),
                section.headingPath(),
                startOffset,
                endOffset,
                rawMarkdown,
                embeddingText,
                tokenCount,
                blockIds,
                overlapBlockIds,
                overlapTokenCount,
                blockFragments
        );
    }

    private int count(String text) {
        RagTokenCount result = tokenCounter.count(text, RagEmbeddingInputType.DOCUMENT);
        if (options.maxTokens() > result.maxContextTokens()) {
            throw new IllegalArgumentException("maxTokens must not exceed tokenizer context");
        }
        return result.tokenCount();
    }

    private String titleContext(RagCanonicalDocument document, RagMarkdownSection section) {
        String path = section.headingPath().isEmpty()
                ? document.primarySource().docName()
                : String.join(" > ", section.headingPath());
        return "Heading path: " + path + "\n\n";
    }

    private String rawMarkdown(List<BlockUnit> units) {
        return units.stream().map(BlockUnit::rawMarkdown).reduce("", String::concat);
    }

    private List<RagMarkdownBlock> flatten(List<BlockUnit> units) {
        return units.stream().flatMap(unit -> unit.blocks().stream()).toList();
    }

    private List<String> distinctBlockIds(List<RagMarkdownBlock> blocks) {
        Set<String> ids = new LinkedHashSet<>();
        blocks.forEach(block -> ids.add(block.blockId()));
        return List.copyOf(ids);
    }

    private String stableId(String documentId, String sectionId, int chunkIndex, List<String> blockIds) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Object part : List.of(documentId, sectionId, chunkIndex, String.join("\n", blockIds))) {
                digest.update((byte) 0);
                digest.update(String.valueOf(part).getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record SectionPlan(String titleContext, List<BaseGroup> baseGroups) {
    }

    private record BaseGroup(List<BlockUnit> units, boolean overlapWithPrevious) {
        private BaseGroup {
            units = List.copyOf(units);
        }
    }

    private record BlockUnit(List<RagMarkdownBlock> blocks, RagBlockFragment fragment) {
        private BlockUnit(List<RagMarkdownBlock> blocks) {
            this(blocks, null);
        }

        private BlockUnit {
            blocks = List.copyOf(blocks);
            if (blocks.isEmpty() || blocks.getLast().rawMarkdown().isBlank()) {
                throw new IllegalArgumentException("Block unit must end with content");
            }
        }

        private RagMarkdownBlock contentBlock() {
            return blocks.getLast();
        }

        private String rawMarkdown() {
            if (fragment != null) {
                return fragment.rawMarkdown();
            }
            return blocks.stream().map(RagMarkdownBlock::rawMarkdown).reduce("", String::concat);
        }

        private String embeddingMarkdown() {
            return fragment == null
                    ? rawMarkdown()
                    : fragment.embeddingPrefix() + fragment.rawMarkdown() + fragment.embeddingSuffix();
        }

        private int startOffset() {
            return fragment == null ? blocks.getFirst().startOffset() : fragment.startOffset();
        }

        private int endOffset() {
            return fragment == null ? blocks.getLast().endOffset() : fragment.endOffset();
        }

        private BlockUnit withoutLeadingBlankBlocks() {
            return new BlockUnit(List.of(contentBlock()));
        }

        private static BlockUnit fragment(RagMarkdownBlock block, RagBlockFragment fragment) {
            return new BlockUnit(List.of(block), Objects.requireNonNull(fragment));
        }
    }
}

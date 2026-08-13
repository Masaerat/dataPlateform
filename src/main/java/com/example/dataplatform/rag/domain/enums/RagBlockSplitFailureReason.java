package com.example.dataplatform.rag.domain.enums;

public enum RagBlockSplitFailureReason {
    UNSUPPORTED_BLOCK_TYPE,
    MALFORMED_STRUCTURE,
    STRUCTURAL_CONTEXT_EXCEEDS_LIMIT,
    ATOMIC_PART_EXCEEDS_LIMIT
}

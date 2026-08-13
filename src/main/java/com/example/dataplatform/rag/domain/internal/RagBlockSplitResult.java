package com.example.dataplatform.rag.domain.internal;

import java.util.List;
import java.util.Objects;

public record RagBlockSplitResult(
        List<RagBlockFragment> fragments,
        RagBlockSplitFailure failure
) {
    public RagBlockSplitResult {
        fragments = fragments == null ? List.of() : List.copyOf(fragments);
        if (fragments.stream().anyMatch(Objects::isNull)) {
            throw new NullPointerException("fragments must not contain null elements");
        }
        if (fragments.isEmpty() == (failure == null)) {
            throw new IllegalArgumentException("Split result must contain fragments or one failure");
        }
    }

    public static RagBlockSplitResult success(List<RagBlockFragment> fragments) {
        return new RagBlockSplitResult(fragments, null);
    }

    public static RagBlockSplitResult failed(RagBlockSplitFailure failure) {
        return new RagBlockSplitResult(List.of(), Objects.requireNonNull(failure));
    }

    public boolean successful() {
        return failure == null;
    }
}

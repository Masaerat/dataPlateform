package com.example.dataplatform.rag.domain.internal;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public record RagEvaluationCase(
        String caseId,
        String queryText,
        List<String> workspaceKeys,
        List<RagEvaluationTarget> expectedTargets
) {
    public RagEvaluationCase {
        caseId = requireText(caseId, "caseId");
        queryText = requireText(queryText, "queryText");
        if (queryText.length() > RagTextSearchRequest.MAX_QUERY_CHARACTERS) {
            throw new IllegalArgumentException("queryText exceeds the retrieval limit");
        }
        workspaceKeys = normalizeWorkspaceKeys(workspaceKeys);
        expectedTargets = expectedTargets == null ? List.of() : List.copyOf(expectedTargets);
        if (expectedTargets.isEmpty() || expectedTargets.stream().anyMatch(java.util.Objects::isNull)) {
            throw new IllegalArgumentException("expectedTargets must not be empty or contain null");
        }
        Set<RagEvaluationTarget> uniqueTargets = new HashSet<>();
        for (RagEvaluationTarget target : expectedTargets) {
            if (!workspaceKeys.contains(target.workspaceKey())) {
                throw new IllegalArgumentException(
                        "Every target workspace must be included in workspaceKeys");
            }
            if (!uniqueTargets.add(target)) {
                throw new IllegalArgumentException("expectedTargets must be unique");
            }
        }
        rejectOverlappingTargets(expectedTargets);
    }

    private static List<String> normalizeWorkspaceKeys(List<String> workspaceKeys) {
        if (workspaceKeys == null || workspaceKeys.isEmpty()
                || workspaceKeys.size() > RagTextSearchRequest.MAX_WORKSPACE_KEYS) {
            throw new IllegalArgumentException("workspaceKeys size is invalid");
        }
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String workspaceKey : workspaceKeys) {
            normalized.add(requireText(workspaceKey, "workspaceKey"));
        }
        return List.copyOf(normalized);
    }

    private static void rejectOverlappingTargets(List<RagEvaluationTarget> targets) {
        for (int left = 0; left < targets.size(); left++) {
            RagEvaluationTarget first = targets.get(left);
            for (int right = left + 1; right < targets.size(); right++) {
                RagEvaluationTarget second = targets.get(right);
                if (first.workspaceKey().equals(second.workspaceKey())
                        && first.dentryUuid().equals(second.dentryUuid())
                        && (first.chunkId() == null || second.chunkId() == null)) {
                    throw new IllegalArgumentException(
                            "Document-level and chunk-level targets must not overlap");
                }
            }
        }
    }

    private static String requireText(String value, String name) {
        String normalized = value == null ? null : value.trim();
        if (normalized == null || normalized.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return normalized;
    }
}

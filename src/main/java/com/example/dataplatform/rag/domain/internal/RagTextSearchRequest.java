package com.example.dataplatform.rag.domain.internal;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;

import java.util.LinkedHashSet;
import java.util.List;

public record RagTextSearchRequest(
        String queryText,
        List<String> workspaceKeys,
        int topK
) {
    public static final int MAX_QUERY_CHARACTERS = 4_096;
    public static final int MAX_WORKSPACE_KEYS = 100;
    public static final int MAX_TOP_K = 100;

    public RagTextSearchRequest {
        queryText = queryText == null ? null : queryText.trim();
        if (queryText == null || queryText.isEmpty()
                || queryText.length() > MAX_QUERY_CHARACTERS) {
            throw inputFailure("Query text must contain between 1 and "
                    + MAX_QUERY_CHARACTERS + " characters");
        }
        if (workspaceKeys == null || workspaceKeys.isEmpty()
                || workspaceKeys.size() > MAX_WORKSPACE_KEYS) {
            throw inputFailure("Between 1 and " + MAX_WORKSPACE_KEYS
                    + " workspace keys are required");
        }
        LinkedHashSet<String> normalizedKeys = new LinkedHashSet<>();
        for (String workspaceKey : workspaceKeys) {
            String normalized = workspaceKey == null ? null : workspaceKey.trim();
            if (normalized == null || normalized.isEmpty()) {
                throw inputFailure("Workspace keys must not be blank");
            }
            normalizedKeys.add(normalized);
        }
        workspaceKeys = List.copyOf(normalizedKeys);
        if (topK <= 0 || topK > MAX_TOP_K) {
            throw inputFailure("topK must be between 1 and " + MAX_TOP_K);
        }
    }

    private static BusinessException inputFailure(String message) {
        return new BusinessException(ErrorCode.RAG_RETRIEVAL_INPUT_INVALID, message);
    }
}

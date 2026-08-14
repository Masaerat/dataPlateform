package com.example.dataplatform.dingtalk.policy;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

public final class DingtalkDocumentScopePolicy {
    public static final String UNSUPPORTED_TOP_LEVEL_EXTENSION =
            "UNSUPPORTED_TOP_LEVEL_EXTENSION";

    private static final Set<String> EXCLUDED_EXTENSIONS =
            Set.of(".able", ".amind", ".dlink");

    public Optional<String> excludedExtension(String documentName) {
        if (documentName == null || documentName.isBlank()) {
            return Optional.empty();
        }
        String normalized = documentName.trim().toLowerCase(Locale.ROOT);
        int dotIndex = normalized.lastIndexOf('.');
        if (dotIndex < 0) {
            return Optional.empty();
        }
        String extension = normalized.substring(dotIndex);
        return EXCLUDED_EXTENSIONS.contains(extension)
                ? Optional.of(extension)
                : Optional.empty();
    }
}

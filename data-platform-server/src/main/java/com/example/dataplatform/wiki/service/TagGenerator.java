package com.example.dataplatform.wiki.service;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class TagGenerator {
    private static final Pattern ORDER_PREFIX = Pattern.compile("^[0-9]+[_\\-.\\s]+");

    public List<String> generate(String workspaceName, List<String> folderPath) {
        Set<String> tags = new LinkedHashSet<>();
        addTag(tags, workspaceName);
        if (folderPath != null) {
            folderPath.forEach(segment -> addTag(tags, segment));
        }
        return new ArrayList<>(tags);
    }

    private void addTag(Set<String> tags, String rawValue) {
        if (rawValue == null) {
            return;
        }
        String normalized = ORDER_PREFIX.matcher(rawValue.trim()).replaceFirst("").trim();
        if (!normalized.isBlank()) {
            tags.add(normalized);
        }
    }
}

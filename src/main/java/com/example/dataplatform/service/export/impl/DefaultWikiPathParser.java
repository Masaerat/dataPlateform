package com.example.dataplatform.service.export.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.service.export.WikiPathParser;
import com.example.dataplatform.service.export.model.ParsedWikiPath;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;

@Service
public class DefaultWikiPathParser implements WikiPathParser {
    @Override
    public ParsedWikiPath parse(String wikiPath) {
        if (wikiPath == null || wikiPath.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "wikiPath must not be blank");
        }

        List<String> segments = Arrays.stream(wikiPath.replace('\\', '/').split("/"))
                .map(String::trim)
                .filter(segment -> !segment.isEmpty())
                .toList();

        if (segments.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "wikiPath must contain workspace name");
        }
        if (segments.stream().anyMatch(segment -> ".".equals(segment) || "..".equals(segment))) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "wikiPath must not contain traversal segments");
        }

        return new ParsedWikiPath(segments.getFirst(), segments.subList(1, segments.size()));
    }
}

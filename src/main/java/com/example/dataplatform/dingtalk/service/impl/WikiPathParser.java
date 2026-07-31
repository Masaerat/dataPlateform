package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.dingtalk.domain.internal.ParsedWikiPath;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;

/**
 * 将用户输入的知识库路径解析为知识库空间和目录层级。
 */
@Service
public class WikiPathParser {
    
    /**
     * 解析并校验用户输入的钉钉知识库路径。
     */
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

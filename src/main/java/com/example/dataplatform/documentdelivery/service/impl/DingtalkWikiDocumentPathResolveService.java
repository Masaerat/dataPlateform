package com.example.dataplatform.documentdelivery.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.dingtalk.service.impl.DingtalkWikiPathResolver;
import com.example.dataplatform.dingtalk.service.impl.WikiPathParser;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;
import com.example.dataplatform.documentdelivery.domain.internal.ResolvedDocumentSource;
import com.example.dataplatform.documentdelivery.service.DocumentPathResolveService;
import org.springframework.stereotype.Service;

@Service
public class DingtalkWikiDocumentPathResolveService implements DocumentPathResolveService {
    private final WikiPathParser pathParser;
    private final DingtalkWikiPathResolver pathResolver;
    private final DingtalkExportProperties properties;

    public DingtalkWikiDocumentPathResolveService(WikiPathParser pathParser,
                                                  DingtalkWikiPathResolver pathResolver,
                                                  DingtalkExportProperties properties) {
        this.pathParser = pathParser;
        this.pathResolver = pathResolver;
        this.properties = properties;
    }

    @Override
    public ResolvedDocumentSource resolve(String path) {
        String operatorId = resolveOperatorId();
        var parsed = pathParser.parse(path);
        var resolved = pathResolver.resolve(operatorId, parsed);
        return new ResolvedDocumentSource(
                DocumentSourceType.DINGTALK_WIKI,
                path,
                resolved.workspaceName(),
                resolved.folderPath()
        );
    }

    private String resolveOperatorId() {
        String operatorId = properties.getOperatorId();
        if (operatorId == null || operatorId.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "dingtalk.export.operator-id must be configured");
        }
        return operatorId.trim();
    }
}

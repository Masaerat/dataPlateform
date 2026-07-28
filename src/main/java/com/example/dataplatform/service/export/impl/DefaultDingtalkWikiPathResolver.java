package com.example.dataplatform.service.export.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.service.dingtalk.DingtalkClient;
import com.example.dataplatform.service.dingtalk.model.DingtalkNode;
import com.example.dataplatform.service.dingtalk.model.DingtalkWorkspace;
import com.example.dataplatform.service.export.DingtalkWikiPathResolver;
import com.example.dataplatform.service.export.model.ParsedWikiPath;
import com.example.dataplatform.service.export.model.ResolvedWikiFolder;
import org.springframework.stereotype.Service;

@Service
public class DefaultDingtalkWikiPathResolver implements DingtalkWikiPathResolver {
    private final DingtalkClient dingtalkClient;

    public DefaultDingtalkWikiPathResolver(DingtalkClient dingtalkClient) {
        this.dingtalkClient = dingtalkClient;
    }

    @Override
    public ResolvedWikiFolder resolve(String operatorId, ParsedWikiPath parsed) {
        DingtalkWorkspace workspace = findWorkspace(operatorId, parsed.workspaceName());
        String currentNodeId = workspace.rootNodeId();
        for (String segment : parsed.folderPath()) {
            currentNodeId = findChildFolder(operatorId, currentNodeId, segment).nodeId();
        }
        return new ResolvedWikiFolder(workspace.name(), parsed.folderPath(), currentNodeId);
    }

    private DingtalkWorkspace findWorkspace(String operatorId, String workspaceName) {
        String nextToken = null;
        do {
            var page = dingtalkClient.listWorkspaces(operatorId, nextToken);
            for (DingtalkWorkspace workspace : page.items()) {
                if (workspace.name().equals(workspaceName)) {
                    return workspace;
                }
            }
            nextToken = page.nextToken();
        } while (nextToken != null && !nextToken.isBlank());
        throw new BusinessException(ErrorCode.DINGTALK_WORKSPACE_NOT_FOUND, "Workspace not found: " + workspaceName);
    }

    private DingtalkNode findChildFolder(String operatorId, String parentNodeId, String segment) {
        String nextToken = null;
        do {
            var page = dingtalkClient.listNodes(operatorId, parentNodeId, nextToken);
            for (DingtalkNode node : page.items()) {
                if (node.isFolder() && node.name().equals(segment)) {
                    return node;
                }
            }
            nextToken = page.nextToken();
        } while (nextToken != null && !nextToken.isBlank());
        throw new BusinessException(ErrorCode.DINGTALK_NODE_NOT_FOUND, "Node not found: " + segment);
    }
}

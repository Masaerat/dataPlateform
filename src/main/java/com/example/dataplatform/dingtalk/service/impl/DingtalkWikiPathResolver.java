package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.dingtalk.client.DingtalkClient;
import com.example.dataplatform.dingtalk.client.response.DingtalkNode;
import com.example.dataplatform.dingtalk.client.response.DingtalkWorkspace;
import com.example.dataplatform.dingtalk.domain.internal.ParsedWikiPath;
import com.example.dataplatform.dingtalk.domain.internal.ResolvedWikiFolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 通过钉钉 API 将知识库路径解析为具体节点。
 */
@Slf4j
@Service
public class DingtalkWikiPathResolver {
    private final DingtalkClient dingtalkClient;

    /**
     * 创建 DingtalkWikiPathResolver 实例并注入所需依赖。
     */
    public DingtalkWikiPathResolver(DingtalkClient dingtalkClient) {
        this.dingtalkClient = dingtalkClient;
    }

    
    /**
     * 解析业务路径并确认远端目录存在。
     */
    public ResolvedWikiFolder resolve(String operatorId, ParsedWikiPath parsed) {
        log.debug("Resolving DingTalk wiki path, workspaceName={}, folderPath={}",
                parsed.workspaceName(), parsed.folderPath());
        DingtalkWorkspace workspace = findWorkspace(operatorId, parsed.workspaceName());
        String currentNodeId = workspace.rootNodeId();
        for (String segment : parsed.folderPath()) {
            currentNodeId = findChildFolder(operatorId, currentNodeId, segment).nodeId();
        }
        log.debug("Resolved DingTalk wiki path, workspaceName={}, folderPath={}, nodeId={}",
                workspace.name(), parsed.folderPath(), currentNodeId);
        return new ResolvedWikiFolder(workspace.name(), parsed.folderPath(), currentNodeId);
    }

    /**
     * 按名称分页查找钉钉知识库空间。
     */
    private DingtalkWorkspace findWorkspace(String operatorId, String workspaceName) {
        String nextToken = null;
        do {
            var page = dingtalkClient.listWorkspaces(operatorId, nextToken);
            for (DingtalkWorkspace workspace : page.items()) {
                if (workspace.name().equals(workspaceName)) {
                    log.debug("Matched DingTalk workspace, workspaceName={}, workspaceId={}, rootNodeId={}",
                            workspace.name(), workspace.workspaceId(), workspace.rootNodeId());
                    return workspace;
                }
            }
            nextToken = page.nextToken();
        } while (nextToken != null && !nextToken.isBlank());
        log.warn("DingTalk workspace not found, workspaceName={}", workspaceName);
        throw new BusinessException(ErrorCode.DINGTALK_WORKSPACE_NOT_FOUND, "Workspace not found: " + workspaceName);
    }

    /**
     * 在指定父节点下查找名称匹配的子目录。
     */
    private DingtalkNode findChildFolder(String operatorId, String parentNodeId, String segment) {
        String nextToken = null;
        do {
            var page = dingtalkClient.listNodes(operatorId, parentNodeId, nextToken);
            for (DingtalkNode node : page.items()) {
                if (node.isFolder() && node.name().equals(segment)) {
                    log.debug("Matched DingTalk folder node, parentNodeId={}, segment={}, nodeId={}",
                            parentNodeId, segment, node.nodeId());
                    return node;
                }
            }
            nextToken = page.nextToken();
        } while (nextToken != null && !nextToken.isBlank());
        log.warn("DingTalk folder node not found, parentNodeId={}, segment={}", parentNodeId, segment);
        throw new BusinessException(ErrorCode.DINGTALK_NODE_NOT_FOUND, "Node not found: " + segment);
    }
}

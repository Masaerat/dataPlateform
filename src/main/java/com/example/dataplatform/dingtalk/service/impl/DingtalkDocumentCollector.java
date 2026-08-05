package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DocumentDeliveryProperties;
import com.example.dataplatform.dingtalk.client.DingtalkClient;
import com.example.dataplatform.dingtalk.client.response.DingtalkNode;
import com.example.dataplatform.dingtalk.domain.internal.CollectedDingtalkDocument;
import com.example.dataplatform.dingtalk.domain.internal.ResolvedWikiFolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 递归采集钉钉知识库目录下的文档节点。
 */
@Slf4j
@Service
public class DingtalkDocumentCollector {
    private final DingtalkClient dingtalkClient;
    private final DocumentDeliveryProperties properties;

    /**
     * 创建 DingtalkDocumentCollector 实例并注入所需依赖。
     */
    public DingtalkDocumentCollector(DingtalkClient dingtalkClient, DocumentDeliveryProperties properties) {
        this.dingtalkClient = dingtalkClient;
        this.properties = properties;
    }

    
    /**
     * 采集指定钉钉知识库目录下的文档列表。
     */
    public List<CollectedDingtalkDocument> collect(String operatorId, ResolvedWikiFolder folder, boolean includeSubfolders) {
        log.debug("Collecting DingTalk documents, rootNodeId={}, folderPath={}, includeSubfolders={}",
                folder.nodeId(), folder.folderPath(), includeSubfolders);
        List<CollectedDingtalkDocument> documents = new ArrayList<>();
        collectUnder(operatorId, folder.nodeId(), folder.folderPath(), includeSubfolders, documents);
        log.debug("Collected DingTalk documents, rootNodeId={}, documentCount={}, includeSubfolders={}",
                folder.nodeId(), documents.size(), includeSubfolders);
        return documents;
    }

    /**
     * 从指定节点开始分页采集文档，并按需递归子目录。
     */
    private void collectUnder(String operatorId, String parentNodeId, List<String> currentPath,
                              boolean includeSubfolders, List<CollectedDingtalkDocument> documents) {
        String nextToken = null;
        do {
            var page = dingtalkClient.listNodes(operatorId, parentNodeId, nextToken);
            log.debug("Listed DingTalk nodes, parentNodeId={}, currentPath={}, itemCount={}, hasNextPage={}",
                    parentNodeId, currentPath, page.items().size(), page.nextToken() != null && !page.nextToken().isBlank());
            for (DingtalkNode node : page.items()) {
                List<String> nodePath = new ArrayList<>(currentPath);
                nodePath.add(node.name());
                if (node.isFile()) {
                    documents.add(new CollectedDingtalkDocument(
                            node.nodeId(),
                            node.name(),
                            nodePath,
                            node.remoteUpdatedAt(),
                            node.remoteVersion()
                    ));
                    if (documents.size() > properties.getMaxDocumentsPerJob()) {
                        throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_LIMIT_EXCEEDED,
                                "Document delivery job exceeds the configured document limit");
                    }
                    log.debug("Collected DingTalk file node, nodeId={}, name={}, sourcePath={}",
                            node.nodeId(), node.name(), nodePath);
                } else if (node.isFolder() && includeSubfolders) {
                    log.debug("Descending into DingTalk folder node, nodeId={}, name={}, sourcePath={}",
                            node.nodeId(), node.name(), nodePath);
                    collectUnder(operatorId, node.nodeId(), nodePath, true, documents);
                }
            }
            nextToken = page.nextToken();
        } while (nextToken != null && !nextToken.isBlank());
    }
}

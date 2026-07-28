package com.example.dataplatform.service.export.impl;

import com.example.dataplatform.service.dingtalk.DingtalkClient;
import com.example.dataplatform.service.dingtalk.model.DingtalkNode;
import com.example.dataplatform.service.export.DingtalkDocumentCollector;
import com.example.dataplatform.service.export.model.CollectedDingtalkDocument;
import com.example.dataplatform.service.export.model.ResolvedWikiFolder;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class DefaultDingtalkDocumentCollector implements DingtalkDocumentCollector {
    private final DingtalkClient dingtalkClient;

    public DefaultDingtalkDocumentCollector(DingtalkClient dingtalkClient) {
        this.dingtalkClient = dingtalkClient;
    }

    @Override
    public List<CollectedDingtalkDocument> collect(String operatorId, ResolvedWikiFolder folder, boolean includeSubfolders) {
        List<CollectedDingtalkDocument> documents = new ArrayList<>();
        collectUnder(operatorId, folder.nodeId(), folder.folderPath(), includeSubfolders, documents);
        return documents;
    }

    private void collectUnder(String operatorId, String parentNodeId, List<String> currentPath,
                              boolean includeSubfolders, List<CollectedDingtalkDocument> documents) {
        String nextToken = null;
        do {
            var page = dingtalkClient.listNodes(operatorId, parentNodeId, nextToken);
            for (DingtalkNode node : page.items()) {
                List<String> nodePath = new ArrayList<>(currentPath);
                nodePath.add(node.name());
                if (node.isFile()) {
                    documents.add(new CollectedDingtalkDocument(node.nodeId(), node.name(), nodePath));
                } else if (node.isFolder() && includeSubfolders) {
                    collectUnder(operatorId, node.nodeId(), nodePath, true, documents);
                }
            }
            nextToken = page.nextToken();
        } while (nextToken != null && !nextToken.isBlank());
    }
}

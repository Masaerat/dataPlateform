package com.example.dataplatform.service.export.model;

import java.util.List;

public record ParsedWikiPath(String workspaceName, List<String> folderPath) {
}

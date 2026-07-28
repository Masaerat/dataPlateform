package com.example.dataplatform.service.export;

import com.example.dataplatform.service.export.model.ParsedWikiPath;
import com.example.dataplatform.service.export.model.ResolvedWikiFolder;

public interface DingtalkWikiPathResolver {
    ResolvedWikiFolder resolve(String operatorId, ParsedWikiPath parsed);
}

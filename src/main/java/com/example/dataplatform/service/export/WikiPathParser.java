package com.example.dataplatform.service.export;

import com.example.dataplatform.service.export.model.ParsedWikiPath;

public interface WikiPathParser {
    ParsedWikiPath parse(String wikiPath);
}

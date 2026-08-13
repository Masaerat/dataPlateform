package com.example.dataplatform.rag.domain.enums;

public enum RagBlockSplitStrategy {
    NONE,
    TABLE_ROWS_WITH_HEADER,
    TABLE_CELL_SAFE_BOUNDARIES,
    FENCED_CODE_BLANK_LINE_GROUPS,
    FENCED_CODE_LINES,
    LIST_TOP_LEVEL_ITEMS
}

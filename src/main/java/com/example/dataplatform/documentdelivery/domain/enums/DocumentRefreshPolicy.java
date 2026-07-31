package com.example.dataplatform.documentdelivery.domain.enums;

/**
 * 文档交付任务使用缓存或重新导出的策略。
 */
public enum DocumentRefreshPolicy {
    USE_CACHE,
    REFRESH_IF_STALE,
    FORCE_REFRESH
}

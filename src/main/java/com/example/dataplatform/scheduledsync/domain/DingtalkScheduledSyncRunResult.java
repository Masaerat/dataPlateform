package com.example.dataplatform.scheduledsync.domain;

/**
 * 一次定时同步触发的提交结果。
 */
public record DingtalkScheduledSyncRunResult(int submitted, int skippedActive, int failed) {
}

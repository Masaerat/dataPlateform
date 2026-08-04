package com.example.dataplatform.documentdelivery.recovery;

import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.documentdelivery.mapper.DocumentDeliveryJobMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 启动时终结因应用退出而遗留的文档交付任务。
 */
@Slf4j
@Service
public class DocumentDeliveryRecoveryService {
    private static final String INTERRUPTED_MESSAGE = "应用重启，文档交付任务已中断，请重新发起。";

    private final DocumentDeliveryJobMapper deliveryJobMapper;

    public DocumentDeliveryRecoveryService(DocumentDeliveryJobMapper deliveryJobMapper) {
        this.deliveryJobMapper = deliveryJobMapper;
    }

    public int failInterruptedJobs(LocalDateTime cutoff) {
        LocalDateTime finishedAt = LocalDateTime.now();
        int recovered = deliveryJobMapper.failNonTerminalJobsUpdatedBefore(
                cutoff,
                ErrorCode.DOCUMENT_DELIVERY_INTERRUPTED.name(),
                INTERRUPTED_MESSAGE,
                finishedAt);
        if (recovered > 0) {
            log.warn("Failed interrupted document delivery jobs during startup, cutoff={}, recoveredCount={}",
                    cutoff, recovered);
        }
        return recovered;
    }
}

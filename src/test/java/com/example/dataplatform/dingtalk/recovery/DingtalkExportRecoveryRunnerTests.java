package com.example.dataplatform.dingtalk.recovery;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class DingtalkExportRecoveryRunnerTests {
    @Test
    void usesRunnerConstructionTimeAsStartupRecoveryBoundary() {
        DingtalkExportRecoveryService recoveryService = mock(DingtalkExportRecoveryService.class);
        LocalDateTime beforeConstruction = LocalDateTime.now();
        DingtalkExportRecoveryRunner runner = new DingtalkExportRecoveryRunner(recoveryService);
        LocalDateTime afterConstruction = LocalDateTime.now();

        runner.run(null);

        ArgumentCaptor<LocalDateTime> cutoffCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(recoveryService).failInterruptedJobs(cutoffCaptor.capture());
        assertThat(cutoffCaptor.getValue())
                .isBetween(beforeConstruction, afterConstruction);
    }
}

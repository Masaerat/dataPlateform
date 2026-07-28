package com.example.dataplatform.service.export;

import java.nio.file.Path;

public interface DingtalkDocumentTaskScheduler {
    void process(String operatorId, String jobId, Path jobOutputRoot);
}

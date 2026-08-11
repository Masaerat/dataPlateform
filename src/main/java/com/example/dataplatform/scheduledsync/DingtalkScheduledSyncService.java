package com.example.dataplatform.scheduledsync;

import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.config.DingtalkScheduledSyncProperties;
import com.example.dataplatform.dingtalk.domain.dto.DingtalkMarkdownExportCreateRequest;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportJobMapper;
import com.example.dataplatform.dingtalk.service.DingtalkMarkdownExportService;
import com.example.dataplatform.scheduledsync.domain.DingtalkScheduledSyncRunResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 将配置的 Wiki 路径转换为现有钉钉导出任务。
 */
@Slf4j
@Service
public class DingtalkScheduledSyncService {
    private final DingtalkScheduledSyncProperties properties;
    private final DingtalkExportProperties exportProperties;
    private final DingtalkExportJobMapper jobMapper;
    private final DingtalkMarkdownExportService exportService;

    public DingtalkScheduledSyncService(DingtalkScheduledSyncProperties properties,
                                        DingtalkExportProperties exportProperties,
                                        DingtalkExportJobMapper jobMapper,
                                        DingtalkMarkdownExportService exportService) {
        this.properties = properties;
        this.exportProperties = exportProperties;
        this.jobMapper = jobMapper;
        this.exportService = exportService;
    }

    /**
     * 提交本轮配置的同步任务；同一路径已有活跃任务时跳过。
     */
    public DingtalkScheduledSyncRunResult synchronizeConfiguredPaths() {
        var wikiPaths = normalizedWikiPaths();
        if (wikiPaths.isEmpty()) {
            log.warn("Skipped scheduled DingTalk sync because no wiki paths are configured");
            return new DingtalkScheduledSyncRunResult(0, 0, 0);
        }

        int submitted = 0;
        int skippedActive = 0;
        int failed = 0;
        String outputDirectory = resolveOutputDirectory();
        LocalDateTime activeCutoff = LocalDateTime.now().minusSeconds(exportProperties.getJobTimeoutSeconds());

        for (String wikiPath : wikiPaths) {
            try {
                if (jobMapper.countRecentActiveByWikiPath(wikiPath, activeCutoff) > 0) {
                    skippedActive++;
                    log.info("Skipped scheduled DingTalk sync because an active job exists, wikiPath={}", wikiPath);
                    continue;
                }

                DingtalkMarkdownExportCreateRequest request = new DingtalkMarkdownExportCreateRequest();
                request.setWikiPath(wikiPath);
                request.setIncludeSubfolders(properties.isIncludeSubfolders());
                request.setOutputDirectory(outputDirectory);
                var response = exportService.create(request);
                submitted++;
                log.info("Submitted scheduled DingTalk sync, wikiPath={}, jobId={}", wikiPath, response.getJobId());
            } catch (RuntimeException exception) {
                failed++;
                log.error("Failed to submit scheduled DingTalk sync, wikiPath={}", wikiPath, exception);
            }
        }

        log.info("Finished scheduled DingTalk sync trigger, submitted={}, skippedActive={}, failed={}",
                submitted, skippedActive, failed);
        return new DingtalkScheduledSyncRunResult(submitted, skippedActive, failed);
    }

    private LinkedHashSet<String> normalizedWikiPaths() {
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        if (properties.getWikiPaths() == null) {
            return normalized;
        }
        List<String> candidates = properties.getWikiPaths().stream()
                .filter(path -> path != null && !path.isBlank())
                .map(this::normalizeWikiPath)
                .filter(path -> !path.isEmpty())
                .distinct()
                .sorted(java.util.Comparator.comparingInt(this::pathDepth).thenComparing(String::compareTo))
                .toList();
        for (String candidate : candidates) {
            String ancestor = normalized.stream()
                    .filter(existing -> candidate.startsWith(existing + "/"))
                    .findFirst()
                    .orElse(null);
            if (ancestor != null) {
                log.warn("Skipped overlapping scheduled DingTalk wiki path, wikiPath={}, coveredBy={}",
                        candidate, ancestor);
                continue;
            }
            normalized.add(candidate);
        }
        return normalized;
    }

    private String normalizeWikiPath(String path) {
        return java.util.Arrays.stream(path.trim().replace('\\', '/').split("/+"))
                .map(String::trim)
                .filter(segment -> !segment.isEmpty())
                .collect(java.util.stream.Collectors.joining("/"));
    }

    private int pathDepth(String path) {
        return path.isEmpty() ? 0 : path.split("/").length;
    }

    private String resolveOutputDirectory() {
        if (properties.getOutputDirectory() != null && !properties.getOutputDirectory().isBlank()) {
            return properties.getOutputDirectory().trim();
        }
        return exportProperties.getDeliveryOutputDirectory();
    }
}

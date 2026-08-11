package com.example.dataplatform.scheduledsync;

import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.config.DingtalkScheduledSyncProperties;
import com.example.dataplatform.dingtalk.domain.dto.DingtalkMarkdownExportCreateRequest;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportCreateResponse;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportJobMapper;
import com.example.dataplatform.dingtalk.service.DingtalkMarkdownExportService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DingtalkScheduledSyncServiceTests {
    @Mock
    private DingtalkExportJobMapper jobMapper;
    @Mock
    private DingtalkMarkdownExportService exportService;

    @Test
    void submitsDistinctConfiguredPathsAndSkipsAnActivePath() {
        DingtalkScheduledSyncProperties properties = new DingtalkScheduledSyncProperties();
        properties.setWikiPaths(List.of(" Wiki A/Folder ", "Wiki B/Folder", "Wiki A/Folder", "  "));
        properties.setIncludeSubfolders(false);
        properties.setOutputDirectory(" E:/scheduled-exports ");
        DingtalkExportProperties exportProperties = new DingtalkExportProperties();

        when(jobMapper.countRecentActiveByWikiPath(
                org.mockito.ArgumentMatchers.eq("Wiki A/Folder"), any())).thenReturn(0);
        when(jobMapper.countRecentActiveByWikiPath(
                org.mockito.ArgumentMatchers.eq("Wiki B/Folder"), any())).thenReturn(1);
        when(exportService.create(any())).thenReturn(
                new DingtalkMarkdownExportCreateResponse("exp_scheduled", DingtalkExportJobStatus.PENDING));

        var service = new DingtalkScheduledSyncService(properties, exportProperties, jobMapper, exportService);

        var result = service.synchronizeConfiguredPaths();

        assertThat(result.submitted()).isEqualTo(1);
        assertThat(result.skippedActive()).isEqualTo(1);
        assertThat(result.failed()).isZero();
        ArgumentCaptor<DingtalkMarkdownExportCreateRequest> request =
                ArgumentCaptor.forClass(DingtalkMarkdownExportCreateRequest.class);
        verify(exportService).create(request.capture());
        assertThat(request.getValue().getWikiPath()).isEqualTo("Wiki A/Folder");
        assertThat(request.getValue().getIncludeSubfolders()).isFalse();
        assertThat(request.getValue().getOutputDirectory()).isEqualTo("E:/scheduled-exports");
    }

    @Test
    void isolatesSubmissionFailureAndFallsBackToDeliveryOutputDirectory() {
        DingtalkScheduledSyncProperties properties = new DingtalkScheduledSyncProperties();
        properties.setWikiPaths(List.of("Wiki A/Folder", "Wiki B/Folder"));
        DingtalkExportProperties exportProperties = new DingtalkExportProperties();
        exportProperties.setDeliveryOutputDirectory("E:/delivery-output");

        when(jobMapper.countRecentActiveByWikiPath(any(), any())).thenReturn(0);
        when(exportService.create(any()))
                .thenThrow(new IllegalStateException("first path failed"))
                .thenReturn(new DingtalkMarkdownExportCreateResponse("exp_second", DingtalkExportJobStatus.PENDING));

        var service = new DingtalkScheduledSyncService(properties, exportProperties, jobMapper, exportService);

        var result = service.synchronizeConfiguredPaths();

        assertThat(result.submitted()).isEqualTo(1);
        assertThat(result.skippedActive()).isZero();
        assertThat(result.failed()).isEqualTo(1);
        ArgumentCaptor<DingtalkMarkdownExportCreateRequest> requests =
                ArgumentCaptor.forClass(DingtalkMarkdownExportCreateRequest.class);
        verify(exportService, org.mockito.Mockito.times(2)).create(requests.capture());
        assertThat(requests.getAllValues())
                .extracting(DingtalkMarkdownExportCreateRequest::getOutputDirectory)
                .containsOnly("E:/delivery-output");
    }

    @Test
    void doesNothingWhenNoUsableWikiPathIsConfigured() {
        DingtalkScheduledSyncProperties properties = new DingtalkScheduledSyncProperties();
        properties.setWikiPaths(List.of(" "));

        var service = new DingtalkScheduledSyncService(
                properties, new DingtalkExportProperties(), jobMapper, exportService);

        assertThat(service.synchronizeConfiguredPaths())
                .isEqualTo(new com.example.dataplatform.scheduledsync.domain.DingtalkScheduledSyncRunResult(0, 0, 0));
        org.mockito.Mockito.verifyNoInteractions(jobMapper, exportService);
    }

    @Test
    void keepsAncestorPathAndRetainsDisjointSubtrees() {
        DingtalkScheduledSyncProperties properties = new DingtalkScheduledSyncProperties();
        properties.setWikiPaths(List.of(
                "Workspace/01_Standards",
                "Workspace",
                "Other\\Folder A",
                "Other/Folder B",
                "Workspace/10_NotPrefix",
                "Segment/1",
                "Segment/10"
        ));
        DingtalkExportProperties exportProperties = new DingtalkExportProperties();
        exportProperties.setDeliveryOutputDirectory("E:/delivery-output");
        when(jobMapper.countRecentActiveByWikiPath(any(), any())).thenReturn(0);
        when(exportService.create(any())).thenReturn(
                new DingtalkMarkdownExportCreateResponse("exp_scheduled", DingtalkExportJobStatus.PENDING));

        var service = new DingtalkScheduledSyncService(properties, exportProperties, jobMapper, exportService);

        var result = service.synchronizeConfiguredPaths();

        assertThat(result.submitted()).isEqualTo(5);
        ArgumentCaptor<DingtalkMarkdownExportCreateRequest> requests =
                ArgumentCaptor.forClass(DingtalkMarkdownExportCreateRequest.class);
        verify(exportService, org.mockito.Mockito.times(5)).create(requests.capture());
        assertThat(requests.getAllValues())
                .extracting(DingtalkMarkdownExportCreateRequest::getWikiPath)
                .containsExactly("Workspace", "Other/Folder A", "Other/Folder B", "Segment/1", "Segment/10");
    }
}

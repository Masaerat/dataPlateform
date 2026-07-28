package com.example.dataplatform.service.impl;

import com.example.dataplatform.dto.DingtalkMarkdownExportCreateRequest;
import com.example.dataplatform.entity.DingtalkExportDocument;
import com.example.dataplatform.entity.DingtalkExportJob;
import com.example.dataplatform.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.enums.DingtalkExportJobStatus;
import com.example.dataplatform.mapper.DingtalkExportDocumentMapper;
import com.example.dataplatform.mapper.DingtalkExportJobMapper;
import com.example.dataplatform.service.export.DingtalkDocumentCollector;
import com.example.dataplatform.service.export.DingtalkDocumentTaskScheduler;
import com.example.dataplatform.service.export.DingtalkWikiPathResolver;
import com.example.dataplatform.service.export.WikiPathParser;
import com.example.dataplatform.service.export.model.CollectedDingtalkDocument;
import com.example.dataplatform.service.export.model.ParsedWikiPath;
import com.example.dataplatform.service.export.model.ResolvedWikiFolder;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DingtalkMarkdownExportServiceImplTests {
    @Mock
    private DingtalkExportJobMapper jobMapper;
    @Mock
    private DingtalkExportDocumentMapper documentMapper;
    @Mock
    private WikiPathParser pathParser;
    @Mock
    private DingtalkWikiPathResolver pathResolver;
    @Mock
    private DingtalkDocumentCollector documentCollector;
    @Mock
    private DingtalkDocumentTaskScheduler taskScheduler;

    private final Executor sameThreadExecutor = Runnable::run;

    @Test
    void createPersistsJobDiscoversDocumentsAndSchedulesExport() {
        DingtalkMarkdownExportCreateRequest request = new DingtalkMarkdownExportCreateRequest();
        request.setOperatorId("operator-1");
        request.setWikiPath("workspace/folder");
        request.setOutputDirectory("E:/exports/dingtalk");

        ParsedWikiPath parsed = new ParsedWikiPath("workspace", List.of("folder"));
        ResolvedWikiFolder folder = new ResolvedWikiFolder("workspace", List.of("folder"), "node-1");
        AtomicReference<DingtalkExportJob> persistedJob = new AtomicReference<>();

        when(pathParser.parse("workspace/folder")).thenReturn(parsed);
        doAnswer(invocation -> {
            persistedJob.set(invocation.getArgument(0));
            return 1;
        }).when(jobMapper).insert(any());
        when(jobMapper.findByJobId(any())).thenAnswer(invocation -> persistedJob.get());
        when(pathResolver.resolve("operator-1", parsed)).thenReturn(folder);
        when(documentCollector.collect("operator-1", folder, true))
                .thenReturn(List.of(new CollectedDingtalkDocument("doc-1", "Doc 1", List.of("folder", "Doc 1"))));
        when(documentMapper.findByJobId(any())).thenAnswer(invocation -> {
            DingtalkExportDocument document = new DingtalkExportDocument();
            document.setStatus(DingtalkExportDocumentStatus.SUCCESS);
            return List.of(document);
        });

        var service = new DingtalkMarkdownExportServiceImpl(jobMapper, documentMapper, pathParser,
                pathResolver, documentCollector, taskScheduler, sameThreadExecutor, new ObjectMapper());

        var response = service.create(request);

        assertThat(response.getJobId()).startsWith("exp_");
        assertThat(response.getStatus()).isEqualTo(DingtalkExportJobStatus.PENDING);
        assertThat(persistedJob.get().getFolderPathJson()).isEqualTo("[\"folder\"]");
        ArgumentCaptor<List<DingtalkExportDocument>> documents = ArgumentCaptor.forClass(List.class);
        verify(documentMapper).batchInsert(documents.capture());
        assertThat(documents.getValue()).hasSize(1);
        assertThat(documents.getValue().getFirst().getStatus()).isEqualTo(DingtalkExportDocumentStatus.PENDING);
        verify(taskScheduler).process(eq("operator-1"), eq(response.getJobId()), any());
        assertThat(persistedJob.get().getStatus()).isEqualTo(DingtalkExportJobStatus.SUCCESS);
        assertThat(persistedJob.get().getExportedDocs()).isEqualTo(1);
    }

    @Test
    void getMapsPersistedJobAndParsesFolderPath() {
        DingtalkExportJob job = new DingtalkExportJob();
        job.setJobId("exp_001");
        job.setStatus(DingtalkExportJobStatus.SUCCESS);
        job.setWikiPath("workspace/folder");
        job.setWorkspaceName("workspace");
        job.setFolderPathJson("[\"folder\",\"child\"]");
        job.setOutputDirectory("E:/exports/dingtalk/exp_001");
        job.setTotalDocs(2);
        job.setExportedDocs(2);
        job.setFailedDocs(0);
        when(jobMapper.findByJobId("exp_001")).thenReturn(job);

        var service = new DingtalkMarkdownExportServiceImpl(jobMapper, documentMapper, pathParser,
                pathResolver, documentCollector, taskScheduler, sameThreadExecutor, new ObjectMapper());

        var response = service.get("exp_001");

        assertThat(response.getJobId()).isEqualTo("exp_001");
        assertThat(response.getFolderPath()).containsExactly("folder", "child");
        assertThat(response.getExportedDocs()).isEqualTo(2);
    }
}

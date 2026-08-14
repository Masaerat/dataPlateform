package com.example.dataplatform.dingtalk.service.impl;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkDocumentSyncState;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.domain.internal.CollectedDingtalkDocument;
import com.example.dataplatform.dingtalk.mapper.DingtalkDocumentSyncStateMapper;
import com.example.dataplatform.dingtalk.service.cache.DocumentCacheValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DingtalkDocumentIncrementalPlannerTests {
    @TempDir
    Path tempDir;

    @Mock
    private DingtalkDocumentSyncStateMapper syncStateMapper;

    @Test
    void marksDocumentsAsPendingWhenNewOrRemoteMetadataChangedAndSkippedWhenUnchanged() {
        CollectedDingtalkDocument newDocument = new CollectedDingtalkDocument(
                "doc-new", "New Doc", List.of("folder", "New Doc"), LocalDateTime.parse("2026-07-29T10:00:00"), "v1");
        CollectedDingtalkDocument updatedDocument = new CollectedDingtalkDocument(
                "doc-updated", "Updated Doc", List.of("folder", "Updated Doc"), LocalDateTime.parse("2026-07-29T11:00:00"), "v2");
        CollectedDingtalkDocument unchangedDocument = new CollectedDingtalkDocument(
                "doc-unchanged", "Unchanged Doc", List.of("folder", "Unchanged Doc"), LocalDateTime.parse("2026-07-29T12:00:00"), "v3");

        when(syncStateMapper.findByWorkspaceAndDentryUuid("workspace", "doc-new")).thenReturn(null);
        when(syncStateMapper.findByWorkspaceAndDentryUuid("workspace", "doc-updated"))
                .thenReturn(syncState("doc-updated", LocalDateTime.parse("2026-07-29T10:30:00"), "v1"));
        when(syncStateMapper.findByWorkspaceAndDentryUuid("workspace", "doc-unchanged"))
                .thenReturn(syncStateWithLocalReadme("doc-unchanged", LocalDateTime.parse("2026-07-29T12:00:00"), "v3"));

        DingtalkDocumentIncrementalPlanner planner = planner();
        var plan = planner.createPlan("workspace", tempDir, List.of(newDocument, updatedDocument, unchangedDocument));

        assertThat(plan).extracting(item -> item.document().dentryUuid() + ":" + item.status())
                .containsExactly(
                        "doc-new:" + DingtalkExportDocumentStatus.PENDING,
                        "doc-updated:" + DingtalkExportDocumentStatus.PENDING,
                        "doc-unchanged:" + DingtalkExportDocumentStatus.SKIPPED
                );
    }

    @Test
    void excludesUnsupportedTypeBeforeReadingSyncState() {
        CollectedDingtalkDocument document = new CollectedDingtalkDocument(
                "doc-table", "Rules.ABLE", List.of("folder", "Rules.ABLE"),
                LocalDateTime.parse("2026-07-29T12:00:00"), "v1");

        assertThat(planner().createPlan("workspace", tempDir, List.of(document)))
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.status()).isEqualTo(DingtalkExportDocumentStatus.EXCLUDED);
                    assertThat(item.localPath()).isNull();
                });
        verifyNoInteractions(syncStateMapper);
    }

    @Test
    void marksUnchangedDocumentAsPendingWhenLocalReadmeIsMissing() {
        CollectedDingtalkDocument document = new CollectedDingtalkDocument(
                "doc-1", "Document A", List.of("folder", "Document A"), LocalDateTime.parse("2026-07-29T12:00:00"), "v1");
        DingtalkDocumentSyncState state = syncState("doc-1", LocalDateTime.parse("2026-07-29T12:00:00"), "v1");
        state.setLocalPath(tempDir.resolve("missing-document").toString());
        when(syncStateMapper.findByWorkspaceAndDentryUuid("workspace", "doc-1")).thenReturn(state);

        DingtalkDocumentIncrementalPlanner planner = planner();
        var plan = planner.createPlan("workspace", tempDir, List.of(document));

        assertThat(plan).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(DingtalkExportDocumentStatus.PENDING);
            assertThat(item.localPath()).isNull();
        });
    }

    @Test
    void skipsUnchangedDocumentWhenLocalReadmeExists() throws Exception {
        CollectedDingtalkDocument document = new CollectedDingtalkDocument(
                "doc-1", "Document A", List.of("folder", "Document A"), LocalDateTime.parse("2026-07-29T12:00:00"), "v1");
        DingtalkDocumentSyncState state = syncStateWithLocalReadme("doc-1", LocalDateTime.parse("2026-07-29T12:00:00"), "v1");
        when(syncStateMapper.findByWorkspaceAndDentryUuid("workspace", "doc-1")).thenReturn(state);

        DingtalkDocumentIncrementalPlanner planner = planner();
        var plan = planner.createPlan("workspace", tempDir, List.of(document));

        assertThat(plan).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(DingtalkExportDocumentStatus.SKIPPED);
            assertThat(item.localPath()).isEqualTo(state.getLocalPath());
        });
    }

    @Test
    void treatsSubSecondDifferenceAsUnchangedForSecondPrecisionDatabase() {
        CollectedDingtalkDocument document = new CollectedDingtalkDocument(
                "doc-1", "Document A", List.of("folder", "Document A"),
                LocalDateTime.parse("2026-07-29T12:00:00.123"), "v1");
        DingtalkDocumentSyncState state = syncStateWithLocalReadme(
                "doc-1", LocalDateTime.parse("2026-07-29T12:00:00"), "v1");
        when(syncStateMapper.findByWorkspaceAndDentryUuid("workspace", "doc-1")).thenReturn(state);

        DingtalkDocumentIncrementalPlanner planner = planner();

        assertThat(planner.createPlan("workspace", tempDir, List.of(document)))
                .singleElement()
                .extracting(item -> item.status())
                .isEqualTo(DingtalkExportDocumentStatus.SKIPPED);
    }

    @Test
    void marksDocumentAsPendingWhenPublishedManifestIsInvalid() throws Exception {
        CollectedDingtalkDocument document = new CollectedDingtalkDocument(
                "doc-1", "Document A", List.of("folder", "Document A"),
                LocalDateTime.parse("2026-07-29T12:00:00"), "v1");
        DingtalkDocumentSyncState state = syncStateWithLocalReadme(
                "doc-1", LocalDateTime.parse("2026-07-29T12:00:00"), "v1");
        Files.writeString(Path.of(state.getLocalPath()).resolve("manifest.json"), "not-json");
        when(syncStateMapper.findByWorkspaceAndDentryUuid("workspace", "doc-1")).thenReturn(state);

        assertThat(planner().createPlan("workspace", tempDir, List.of(document)))
                .singleElement()
                .extracting(item -> item.status())
                .isEqualTo(DingtalkExportDocumentStatus.PENDING);
    }

    private DingtalkDocumentIncrementalPlanner planner() {
        return new DingtalkDocumentIncrementalPlanner(
                syncStateMapper, new DocumentCacheValidator(new ObjectMapper()));
    }

    private DingtalkDocumentSyncState syncState(String dentryUuid, LocalDateTime remoteUpdatedAt, String remoteVersion) {
        DingtalkDocumentSyncState state = new DingtalkDocumentSyncState();
        state.setWorkspaceName("workspace");
        state.setDentryUuid(dentryUuid);
        state.setRemoteUpdatedAt(remoteUpdatedAt);
        state.setRemoteVersion(remoteVersion);
        return state;
    }

    private DingtalkDocumentSyncState syncStateWithLocalReadme(String dentryUuid, LocalDateTime remoteUpdatedAt, String remoteVersion) {
        try {
            DingtalkDocumentSyncState state = syncState(dentryUuid, remoteUpdatedAt, remoteVersion);
            Path documentDirectory = tempDir.resolve(dentryUuid);
            Files.createDirectories(documentDirectory);
            Files.writeString(documentDirectory.resolve("README.md"), "# Existing\n");
            Files.writeString(documentDirectory.resolve("manifest.json"),
                    "{\"dentryUuid\":\"" + dentryUuid + "\"}");
            state.setLocalPath(documentDirectory.toString());
            return state;
        } catch (Exception exception) {
            throw new RuntimeException(exception);
        }
    }
}

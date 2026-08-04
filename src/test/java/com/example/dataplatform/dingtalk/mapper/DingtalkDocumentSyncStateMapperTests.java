package com.example.dataplatform.dingtalk.mapper;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkDocumentSyncState;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.test.autoconfigure.MybatisTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@MybatisTest
class DingtalkDocumentSyncStateMapperTests {
    @Autowired
    private DingtalkDocumentSyncStateMapper syncStateMapper;

    @Test
    void upsertsAndReadsSyncStateByWorkspaceAndDentryUuid() {
        DingtalkDocumentSyncState state = new DingtalkDocumentSyncState();
        state.setWorkspaceName("workspace");
        state.setDentryUuid("doc-1");
        state.setDocName("Doc 1");
        state.setSourcePathJson("[\"folder\",\"Doc 1\"]");
        state.setRemoteUpdatedAt(LocalDateTime.parse("2026-07-29T10:00:00"));
        state.setRemoteVersion("v1");
        state.setContentHash("hash-1");
        state.setLocalPath("E:/exports/doc-1");
        state.setLastSuccessJobId("exp_001");
        state.setLastExportedAt(LocalDateTime.parse("2026-07-29T10:01:00"));
        state.setCreatedAt(LocalDateTime.parse("2026-07-29T10:01:00"));
        state.setUpdatedAt(LocalDateTime.parse("2026-07-29T10:01:00"));

        assertThat(syncStateMapper.upsert(state)).isEqualTo(1);
        DingtalkDocumentSyncState loaded = syncStateMapper.findByWorkspaceAndDentryUuid("workspace", "doc-1");
        assertThat(loaded.getRemoteVersion()).isEqualTo("v1");

        state.setRemoteVersion("v2");
        state.setLocalPath("E:/exports/doc-1-v2");
        state.setUpdatedAt(LocalDateTime.parse("2026-07-29T11:00:00"));
        assertThat(syncStateMapper.upsert(state)).isEqualTo(1);

        loaded = syncStateMapper.findByWorkspaceAndDentryUuid("workspace", "doc-1");
        assertThat(loaded.getRemoteVersion()).isEqualTo("v2");
        assertThat(loaded.getLocalPath()).isEqualTo("E:/exports/doc-1-v2");
    }

    @Test
    void doesNotLetOlderRemoteStateReplaceNewerPublishedCache() {
        DingtalkDocumentSyncState newer = state(
                "v2", "E:/cache/doc-1/v2", LocalDateTime.parse("2026-07-29T12:00:00"));
        DingtalkDocumentSyncState older = state(
                "v1", "E:/cache/doc-1/v1", LocalDateTime.parse("2026-07-29T11:00:00"));

        assertThat(syncStateMapper.updateIfNotOlder(newer)).isEqualTo(1);
        assertThat(syncStateMapper.updateIfNotOlder(older)).isZero();

        DingtalkDocumentSyncState loaded = syncStateMapper.findByWorkspaceAndDentryUuid("workspace", "doc-1");
        assertThat(loaded.getRemoteVersion()).isEqualTo("v2");
        assertThat(loaded.getLocalPath()).isEqualTo("E:/cache/doc-1/v2");
    }

    @Test
    void retriesConditionalUpdateWhenConcurrentInitialInsertWins() {
        DingtalkDocumentSyncStateMapper mapper = mock(
                DingtalkDocumentSyncStateMapper.class, CALLS_REAL_METHODS);
        DingtalkDocumentSyncState candidate = state(
                "v1", "E:/cache/doc-1/v1", LocalDateTime.parse("2026-07-29T12:00:00"));
        when(mapper.updateExistingIfNotOlder(candidate)).thenReturn(0, 1);
        when(mapper.findByWorkspaceAndDentryUuid("workspace", "doc-1")).thenReturn(null);
        when(mapper.insert(candidate)).thenThrow(new DuplicateKeyException("concurrent insert"));

        assertThat(mapper.updateIfNotOlder(candidate)).isEqualTo(1);

        verify(mapper, times(2)).updateExistingIfNotOlder(candidate);
        verify(mapper).insert(candidate);
    }

    private DingtalkDocumentSyncState state(String remoteVersion, String localPath, LocalDateTime remoteUpdatedAt) {
        DingtalkDocumentSyncState state = new DingtalkDocumentSyncState();
        state.setWorkspaceName("workspace");
        state.setDentryUuid("doc-1");
        state.setDocName("Doc 1");
        state.setSourcePathJson("[\"folder\",\"Doc 1\"]");
        state.setRemoteUpdatedAt(remoteUpdatedAt);
        state.setRemoteVersion(remoteVersion);
        state.setLocalPath(localPath);
        state.setLastSuccessJobId("exp-" + remoteVersion);
        state.setLastExportedAt(remoteUpdatedAt.plusMinutes(1));
        state.setCreatedAt(remoteUpdatedAt.plusMinutes(1));
        state.setUpdatedAt(remoteUpdatedAt.plusMinutes(1));
        return state;
    }
}

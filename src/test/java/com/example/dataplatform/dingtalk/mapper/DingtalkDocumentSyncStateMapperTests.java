package com.example.dataplatform.dingtalk.mapper;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkDocumentSyncState;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.test.autoconfigure.MybatisTest;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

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
}

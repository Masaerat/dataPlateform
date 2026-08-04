package com.example.dataplatform.dingtalk.mapper;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkDocumentSyncState;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.dao.DuplicateKeyException;

/**
 * 钉钉文档同步状态表的数据访问接口。
 */
@Mapper
public interface DingtalkDocumentSyncStateMapper {
    DingtalkDocumentSyncState findByWorkspaceAndDentryUuid(@Param("workspaceName") String workspaceName,
                                                           @Param("dentryUuid") String dentryUuid);

    /**
     * 存在则更新同步状态，不存在则插入。
     */
    default int upsert(DingtalkDocumentSyncState state) {
        int updated = updateByWorkspaceAndDentryUuid(state);
        return updated == 0 ? insert(state) : updated;
    }

    /**
     * 仅在传入远端状态不早于当前记录时更新，不存在记录时插入。
     */
    default int updateIfNotOlder(DingtalkDocumentSyncState state) {
        int updated = updateExistingIfNotOlder(state);
        if (updated > 0) {
            return updated;
        }
        if (findByWorkspaceAndDentryUuid(state.getWorkspaceName(), state.getDentryUuid()) != null) {
            return 0;
        }
        try {
            return insert(state);
        } catch (DuplicateKeyException exception) {
            return updateExistingIfNotOlder(state);
        }
    }

    int insert(DingtalkDocumentSyncState state);

    int updateByWorkspaceAndDentryUuid(DingtalkDocumentSyncState state);

    int updateExistingIfNotOlder(DingtalkDocumentSyncState state);
}

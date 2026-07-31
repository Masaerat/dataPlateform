package com.example.dataplatform.dingtalk.mapper;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkDocumentSyncState;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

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

    int insert(DingtalkDocumentSyncState state);

    int updateByWorkspaceAndDentryUuid(DingtalkDocumentSyncState state);
}

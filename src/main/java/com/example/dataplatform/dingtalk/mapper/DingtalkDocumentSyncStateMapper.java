package com.example.dataplatform.dingtalk.mapper;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkDocumentSyncState;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface DingtalkDocumentSyncStateMapper {
    DingtalkDocumentSyncState findByWorkspaceAndDentryUuid(@Param("workspaceName") String workspaceName,
                                                           @Param("dentryUuid") String dentryUuid);

    default int upsert(DingtalkDocumentSyncState state) {
        int updated = updateByWorkspaceAndDentryUuid(state);
        return updated == 0 ? insert(state) : updated;
    }

    int insert(DingtalkDocumentSyncState state);

    int updateByWorkspaceAndDentryUuid(DingtalkDocumentSyncState state);
}

package com.example.dataplatform.dingtalk.mapper;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportJob;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 钉钉导出任务主表的数据访问接口。
 */
@Mapper
public interface DingtalkExportJobMapper {
    int insert(DingtalkExportJob job);

    DingtalkExportJob findByJobId(String jobId);

    List<DingtalkExportJob> findActiveUpdatedBefore(@Param("updatedBefore") LocalDateTime updatedBefore);

    int countRecentActiveByWikiPath(@Param("wikiPath") String wikiPath,
                                    @Param("updatedAfter") LocalDateTime updatedAfter);

    int updateStatusAndCounts(DingtalkExportJob job);
}

package com.example.dataplatform.dingtalk.mapper;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportJob;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 钉钉导出任务主表的数据访问接口。
 */
@Mapper
public interface DingtalkExportJobMapper {
    int insert(DingtalkExportJob job);

    DingtalkExportJob findByJobId(String jobId);

    int countRecentActiveByWikiPath(@Param("wikiPath") String wikiPath,
                                    @Param("updatedAfter") LocalDateTime updatedAfter);

    int updateStatusAndCounts(DingtalkExportJob job);
}

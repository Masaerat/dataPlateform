package com.example.dataplatform.dingtalk.mapper;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportJob;
import org.apache.ibatis.annotations.Mapper;

/**
 * 钉钉导出任务主表的数据访问接口。
 */
@Mapper
public interface DingtalkExportJobMapper {
    int insert(DingtalkExportJob job);

    DingtalkExportJob findByJobId(String jobId);

    int updateStatusAndCounts(DingtalkExportJob job);
}

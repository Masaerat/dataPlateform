package com.example.dataplatform.mapper;

import com.example.dataplatform.entity.DingtalkExportJob;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface DingtalkExportJobMapper {
    int insert(DingtalkExportJob job);

    DingtalkExportJob findByJobId(String jobId);

    int updateStatusAndCounts(DingtalkExportJob job);
}

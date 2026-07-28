package com.example.dataplatform.mapper;

import com.example.dataplatform.entity.WikiSyncJob;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface WikiSyncJobMapper {
    WikiSyncJob selectByJobId(String jobId);
}

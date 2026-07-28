package com.example.dataplatform.mapper;

import com.example.dataplatform.entity.WikiTag;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface WikiTagMapper {
    WikiTag selectById(Long id);
}

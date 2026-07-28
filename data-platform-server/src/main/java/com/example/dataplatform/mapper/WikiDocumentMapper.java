package com.example.dataplatform.mapper;

import com.example.dataplatform.entity.WikiDocument;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface WikiDocumentMapper {
    WikiDocument selectById(Long id);
}

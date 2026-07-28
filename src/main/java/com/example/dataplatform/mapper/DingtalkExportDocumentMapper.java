package com.example.dataplatform.mapper;

import com.example.dataplatform.entity.DingtalkExportDocument;
import com.example.dataplatform.enums.DingtalkExportDocumentStatus;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface DingtalkExportDocumentMapper {
    int batchInsert(@Param("documents") List<DingtalkExportDocument> documents);

    List<DingtalkExportDocument> findByJobId(String jobId);

    List<DingtalkExportDocument> findByJobIdAndStatus(@Param("jobId") String jobId,
                                                      @Param("status") DingtalkExportDocumentStatus status);

    int updateProgress(DingtalkExportDocument document);
}

package com.example.dataplatform.dingtalk.mapper;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.domain.internal.DingtalkDocumentStatusCount;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 钉钉导出文档明细表的数据访问接口。
 */
@Mapper
public interface DingtalkExportDocumentMapper {
    int batchInsert(@Param("documents") List<DingtalkExportDocument> documents);

    List<DingtalkExportDocument> findByJobId(String jobId);

    List<DingtalkExportDocument> findByJobIdAndStatus(@Param("jobId") String jobId,
                                                      @Param("status") DingtalkExportDocumentStatus status);

    List<DingtalkExportDocument> findByJobIdAndStatuses(@Param("jobId") String jobId,
                                                        @Param("statuses") List<DingtalkExportDocumentStatus> statuses);

    List<DingtalkDocumentStatusCount> countByJobIdGroupByStatus(String jobId);

    List<DingtalkExportDocument> findActiveDocumentsStartedBefore(@Param("jobId") String jobId,
                                                                  @Param("deadline") LocalDateTime deadline);

    int updateProgress(DingtalkExportDocument document);
}

package com.example.dataplatform.mapper;

import com.example.dataplatform.entity.DingtalkExportDocument;
import com.example.dataplatform.enums.DingtalkExportDocumentStatus;
import org.apache.ibatis.annotations.InsertProvider;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

@Mapper
public interface DingtalkExportDocumentMapper {
    @InsertProvider(type = SqlProvider.class, method = "batchInsert")
    int batchInsert(@Param("documents") List<DingtalkExportDocument> documents);

    @Select("SELECT * FROM dingtalk_export_document WHERE job_id = #{jobId} ORDER BY id")
    @Results(id = "documentResult", value = {
            @Result(column = "job_id", property = "jobId"),
            @Result(column = "dentry_uuid", property = "dentryUuid"),
            @Result(column = "doc_name", property = "docName"),
            @Result(column = "source_path_json", property = "sourcePathJson"),
            @Result(column = "local_path", property = "localPath"),
            @Result(column = "status", property = "status", javaType = DingtalkExportDocumentStatus.class),
            @Result(column = "retry_count", property = "retryCount"),
            @Result(column = "max_retry_count", property = "maxRetryCount"),
            @Result(column = "dingtalk_task_id", property = "dingtalkTaskId"),
            @Result(column = "error_code", property = "errorCode"),
            @Result(column = "error_message", property = "errorMessage"),
            @Result(column = "started_at", property = "startedAt"),
            @Result(column = "finished_at", property = "finishedAt"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt")
    })
    List<DingtalkExportDocument> findByJobId(String jobId);

    @Select("SELECT * FROM dingtalk_export_document WHERE job_id = #{jobId} AND status = #{status} ORDER BY id")
    @Results(id = "documentResultByStatus", value = {
            @Result(column = "job_id", property = "jobId"),
            @Result(column = "dentry_uuid", property = "dentryUuid"),
            @Result(column = "doc_name", property = "docName"),
            @Result(column = "source_path_json", property = "sourcePathJson"),
            @Result(column = "local_path", property = "localPath"),
            @Result(column = "status", property = "status", javaType = DingtalkExportDocumentStatus.class),
            @Result(column = "retry_count", property = "retryCount"),
            @Result(column = "max_retry_count", property = "maxRetryCount"),
            @Result(column = "dingtalk_task_id", property = "dingtalkTaskId"),
            @Result(column = "error_code", property = "errorCode"),
            @Result(column = "error_message", property = "errorMessage"),
            @Result(column = "started_at", property = "startedAt"),
            @Result(column = "finished_at", property = "finishedAt"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt")
    })
    List<DingtalkExportDocument> findByJobIdAndStatus(@Param("jobId") String jobId,
                                                      @Param("status") DingtalkExportDocumentStatus status);

    @Update("""
            UPDATE dingtalk_export_document
            SET local_path = #{localPath}, status = #{status}, retry_count = #{retryCount},
                max_retry_count = #{maxRetryCount}, dingtalk_task_id = #{dingtalkTaskId},
                error_code = #{errorCode}, error_message = #{errorMessage}, started_at = #{startedAt},
                finished_at = #{finishedAt}, updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    int updateProgress(DingtalkExportDocument document);

    class SqlProvider {
        public String batchInsert(Map<String, Object> params) {
            @SuppressWarnings("unchecked")
            List<DingtalkExportDocument> documents = (List<DingtalkExportDocument>) params.get("documents");
            String values = IntStream.range(0, documents.size())
                    .mapToObj(index -> """
                            (#{documents[%d].jobId}, #{documents[%d].dentryUuid}, #{documents[%d].docName},
                             #{documents[%d].sourcePathJson}, #{documents[%d].localPath}, #{documents[%d].status},
                             #{documents[%d].retryCount}, #{documents[%d].maxRetryCount}, #{documents[%d].dingtalkTaskId},
                             #{documents[%d].errorCode}, #{documents[%d].errorMessage}, #{documents[%d].startedAt},
                             #{documents[%d].finishedAt}, #{documents[%d].createdAt}, #{documents[%d].updatedAt})
                            """.formatted(index, index, index, index, index, index, index, index, index, index, index,
                            index, index, index, index))
                    .reduce((left, right) -> left + "," + right)
                    .orElseThrow(() -> new IllegalArgumentException("documents must not be empty"));
            return """
                    INSERT INTO dingtalk_export_document (
                        job_id, dentry_uuid, doc_name, source_path_json, local_path, status,
                        retry_count, max_retry_count, dingtalk_task_id, error_code, error_message,
                        started_at, finished_at, created_at, updated_at
                    ) VALUES
                    """ + values;
        }
    }
}

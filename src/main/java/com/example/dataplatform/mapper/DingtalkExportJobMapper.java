package com.example.dataplatform.mapper;

import com.example.dataplatform.entity.DingtalkExportJob;
import com.example.dataplatform.enums.DingtalkExportJobStatus;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface DingtalkExportJobMapper {
    @Insert("""
            INSERT INTO dingtalk_export_job (
                job_id, operator_id, wiki_path, workspace_name, folder_path_json,
                include_subfolders, output_directory, status, total_docs, exported_docs,
                failed_docs, pending_docs, running_docs, message, started_at, finished_at,
                created_at, updated_at
            ) VALUES (
                #{jobId}, #{operatorId}, #{wikiPath}, #{workspaceName}, #{folderPathJson},
                #{includeSubfolders}, #{outputDirectory}, #{status}, #{totalDocs}, #{exportedDocs},
                #{failedDocs}, #{pendingDocs}, #{runningDocs}, #{message}, #{startedAt}, #{finishedAt},
                #{createdAt}, #{updatedAt}
            )
            """)
    int insert(DingtalkExportJob job);

    @Select("SELECT * FROM dingtalk_export_job WHERE job_id = #{jobId}")
    @Results(id = "jobResult", value = {
            @Result(column = "job_id", property = "jobId"),
            @Result(column = "operator_id", property = "operatorId"),
            @Result(column = "wiki_path", property = "wikiPath"),
            @Result(column = "workspace_name", property = "workspaceName"),
            @Result(column = "folder_path_json", property = "folderPathJson"),
            @Result(column = "include_subfolders", property = "includeSubfolders"),
            @Result(column = "output_directory", property = "outputDirectory"),
            @Result(column = "status", property = "status", javaType = DingtalkExportJobStatus.class),
            @Result(column = "total_docs", property = "totalDocs"),
            @Result(column = "exported_docs", property = "exportedDocs"),
            @Result(column = "failed_docs", property = "failedDocs"),
            @Result(column = "pending_docs", property = "pendingDocs"),
            @Result(column = "running_docs", property = "runningDocs"),
            @Result(column = "started_at", property = "startedAt"),
            @Result(column = "finished_at", property = "finishedAt"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt")
    })
    DingtalkExportJob findByJobId(String jobId);

    @Update("""
            UPDATE dingtalk_export_job
            SET status = #{status}, total_docs = #{totalDocs}, exported_docs = #{exportedDocs},
                failed_docs = #{failedDocs}, pending_docs = #{pendingDocs}, running_docs = #{runningDocs},
                message = #{message}, started_at = #{startedAt}, finished_at = #{finishedAt}, updated_at = #{updatedAt}
            WHERE job_id = #{jobId}
            """)
    int updateStatusAndCounts(DingtalkExportJob job);
}

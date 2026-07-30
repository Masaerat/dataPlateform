# 钉钉知识库手动导出 Markdown Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 实现一个可手动触发的钉钉知识库路径导出模块，把指定 `wikiPath` 下的文档导出到调用方指定的本地目录，并按“导出任务 + 文档任务”模型预留后续大批量扩展能力。

**Architecture:** Spring MVC Controller 创建异步导出任务，Service 编排路径解析、文档发现、文档任务落库、线程池并发执行、DOCX 转 Markdown 和本地写入。第一版单机运行，不引入消息队列或分布式调度，但通过 `dingtalk_export_job` 与 `dingtalk_export_document` 分离支持后续扩展。

**Tech Stack:** Java 21, Spring Boot 3.5.16, Spring Web MVC, Validation, MyBatis 3.0.5, MySQL 8, Flyway, Knife4j, Lombok, JUnit 5.

## Global Constraints

- 第一版只实现单机最小闭环，不引入消息队列和分布式调度。
- 导出任务采用异步执行。
- 导出任务和文档任务分离。
- 第一版使用本地线程池执行文档任务。
- 输出形式为展开后的本地 Markdown 目录，不是 zip。
- 直接使用调用方提供的 `outputDirectory` 作为稳定输出根目录，`jobId` 只用于任务追踪，不参与本地路径。
- 钉钉源导出格式只使用 DOCX。
- 默认文档导出并发数为 `3`。
- 文档任务支持有限自动重试；不可恢复错误快速失败；任何 HTTP、文档或 Job 超时都必须落为失败终态，不能让服务一直卡住。
- 密钥只能放在服务端配置中，不能从 API 请求体传入。
- 后端进程只能写入规范化后的请求输出目录下。
- 遵循当前包结构：`controller`, `service`, `service.impl`, `mapper`, `entity`, `dto`, `vo`, `enums`, `util`, `config`。
- 使用 MyBatis Mapper 做持久化，使用 Flyway 做数据库迁移。
- 钉钉远程调用必须封装为独立客户端抽象，测试时模拟远程 API 行为。
- DOCX 转 Markdown 必须放在独立接口后面。

---

## File Structure

### Database

- Create `src/main/resources/db/migration/V1__create_dingtalk_export_tables.sql`: 创建 `dingtalk_export_job` 和 `dingtalk_export_document`。

### Domain And Enums

- Create `src/main/java/com/example/dataplatform/enums/DingtalkExportJobStatus.java`: 导出任务状态。
- Create `src/main/java/com/example/dataplatform/enums/DingtalkExportDocumentStatus.java`: 文档任务状态。
- Create `src/main/java/com/example/dataplatform/entity/DingtalkExportJob.java`: 任务实体。
- Create `src/main/java/com/example/dataplatform/entity/DingtalkExportDocument.java`: 文档任务实体。
- Modify `src/main/java/com/example/dataplatform/common/exception/ErrorCode.java`: 增加钉钉导出模块错误码。

### API DTO / VO

- Create `src/main/java/com/example/dataplatform/dto/DingtalkMarkdownExportCreateRequest.java`: 创建任务请求。
- Create `src/main/java/com/example/dataplatform/vo/DingtalkMarkdownExportCreateResponse.java`: 创建任务响应。
- Create `src/main/java/com/example/dataplatform/vo/DingtalkMarkdownExportJobResponse.java`: 查询任务响应。

### Persistence

- Create `src/main/java/com/example/dataplatform/mapper/DingtalkExportJobMapper.java`: 任务表 MyBatis Mapper。
- Create `src/main/java/com/example/dataplatform/mapper/DingtalkExportDocumentMapper.java`: 文档任务表 MyBatis Mapper。

### Configuration

- Create `src/main/java/com/example/dataplatform/config/DingtalkExportProperties.java`: 导出配置绑定。
- Create `src/main/java/com/example/dataplatform/config/DingtalkExportConfig.java`: 注册导出线程池。
- Modify `src/main/resources/application.yml`: 增加配置默认值。

### DingTalk Client Boundary

- Create `src/main/java/com/example/dataplatform/service/dingtalk/DingtalkClient.java`: 钉钉远程调用抽象。
- Create `src/main/java/com/example/dataplatform/service/dingtalk/model/DingtalkWorkspace.java`: 知识库模型。
- Create `src/main/java/com/example/dataplatform/service/dingtalk/model/DingtalkNode.java`: 节点模型。
- Create `src/main/java/com/example/dataplatform/service/dingtalk/model/DingtalkNodePage.java`: 节点分页结果。
- Create `src/main/java/com/example/dataplatform/service/dingtalk/model/DingtalkExportSubmitResult.java`: 导出提交结果。
- Create `src/main/java/com/example/dataplatform/service/dingtalk/model/DingtalkExportTaskResult.java`: 导出任务查询结果。
- Create `src/main/java/com/example/dataplatform/service/dingtalk/impl/DingtalkHttpClient.java`: 真实钉钉 OpenAPI HTTP 客户端。

### Export Services

- Create `src/main/java/com/example/dataplatform/service/export/WikiPathParser.java`: 解析 `wikiPath`。
- Create `src/main/java/com/example/dataplatform/service/export/model/ParsedWikiPath.java`: 路径解析结果。
- Create `src/main/java/com/example/dataplatform/service/export/DingtalkWikiPathResolver.java`: 定位知识库和目录。
- Create `src/main/java/com/example/dataplatform/service/export/model/ResolvedWikiFolder.java`: 目录定位结果。
- Create `src/main/java/com/example/dataplatform/service/export/DingtalkDocumentCollector.java`: 收集文档并落文档任务。
- Create `src/main/java/com/example/dataplatform/service/export/model/CollectedDingtalkDocument.java`: 收集到的文档。
- Create `src/main/java/com/example/dataplatform/service/export/DocxToMarkdownConverter.java`: 转换接口。
- Create `src/main/java/com/example/dataplatform/service/export/model/MarkdownConversionResult.java`: 转换结果。
- Create `src/main/java/com/example/dataplatform/service/export/impl/SimpleDocxToMarkdownConverter.java`: 第一版 DOCX 转 Markdown。
- Create `src/main/java/com/example/dataplatform/service/export/LocalExportWriter.java`: 本地路径与文件写入。
- Create `src/main/java/com/example/dataplatform/service/export/DingtalkDocumentExportWorker.java`: 单文档任务执行器。
- Create `src/main/java/com/example/dataplatform/service/export/DingtalkDocumentTaskScheduler.java`: 文档任务并发调度。
- Create `src/main/java/com/example/dataplatform/service/DingtalkMarkdownExportService.java`: 对 Controller 暴露的服务接口。
- Create `src/main/java/com/example/dataplatform/service/impl/DingtalkMarkdownExportServiceImpl.java`: 任务编排实现。

### Controller

- Create `src/main/java/com/example/dataplatform/controller/DingtalkMarkdownExportController.java`: REST API。

### Tests

- Create focused unit tests under `src/test/java/com/example/dataplatform/...` matching each service.
- Use fake `DingtalkClient` implementations in tests; do not call real DingTalk.

---

### Task 1: 数据库迁移、状态枚举、实体和错误码

**Files:**
- Create: `src/main/resources/db/migration/V1__create_dingtalk_export_tables.sql`
- Create: `src/main/java/com/example/dataplatform/enums/DingtalkExportJobStatus.java`
- Create: `src/main/java/com/example/dataplatform/enums/DingtalkExportDocumentStatus.java`
- Create: `src/main/java/com/example/dataplatform/entity/DingtalkExportJob.java`
- Create: `src/main/java/com/example/dataplatform/entity/DingtalkExportDocument.java`
- Modify: `src/main/java/com/example/dataplatform/common/exception/ErrorCode.java`
- Test: `src/test/java/com/example/dataplatform/enums/DingtalkExportStatusTests.java`

**Interfaces:**
- Produces: `DingtalkExportJobStatus` enum values `PENDING`, `RUNNING`, `SUCCESS`, `PARTIAL_SUCCESS`, `FAILED`.
- Produces: `DingtalkExportDocumentStatus` enum values `PENDING`, `RUNNING`, `SUCCESS`, `FAILED`, `SKIPPED`.
- Produces: entities with Lombok `@Data`.
- Produces: module error codes in `ErrorCode`.

- [ ] **Step 1: Write failing enum tests**

Create `src/test/java/com/example/dataplatform/enums/DingtalkExportStatusTests.java`:

```java
package com.example.dataplatform.enums;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DingtalkExportStatusTests {
    @Test
    void jobStatusContainsExpectedValues() {
        assertThat(DingtalkExportJobStatus.valueOf("PENDING")).isEqualTo(DingtalkExportJobStatus.PENDING);
        assertThat(DingtalkExportJobStatus.valueOf("RUNNING")).isEqualTo(DingtalkExportJobStatus.RUNNING);
        assertThat(DingtalkExportJobStatus.valueOf("SUCCESS")).isEqualTo(DingtalkExportJobStatus.SUCCESS);
        assertThat(DingtalkExportJobStatus.valueOf("PARTIAL_SUCCESS")).isEqualTo(DingtalkExportJobStatus.PARTIAL_SUCCESS);
        assertThat(DingtalkExportJobStatus.valueOf("FAILED")).isEqualTo(DingtalkExportJobStatus.FAILED);
    }

    @Test
    void documentStatusContainsExpectedValues() {
        assertThat(DingtalkExportDocumentStatus.valueOf("PENDING")).isEqualTo(DingtalkExportDocumentStatus.PENDING);
        assertThat(DingtalkExportDocumentStatus.valueOf("RUNNING")).isEqualTo(DingtalkExportDocumentStatus.RUNNING);
        assertThat(DingtalkExportDocumentStatus.valueOf("SUCCESS")).isEqualTo(DingtalkExportDocumentStatus.SUCCESS);
        assertThat(DingtalkExportDocumentStatus.valueOf("FAILED")).isEqualTo(DingtalkExportDocumentStatus.FAILED);
        assertThat(DingtalkExportDocumentStatus.valueOf("SKIPPED")).isEqualTo(DingtalkExportDocumentStatus.SKIPPED);
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -Dtest=DingtalkExportStatusTests test`

Expected: FAIL because `DingtalkExportJobStatus` and `DingtalkExportDocumentStatus` do not exist.

- [ ] **Step 3: Add enums**

Create `src/main/java/com/example/dataplatform/enums/DingtalkExportJobStatus.java`:

```java
package com.example.dataplatform.enums;

public enum DingtalkExportJobStatus {
    PENDING,
    RUNNING,
    SUCCESS,
    PARTIAL_SUCCESS,
    FAILED
}
```

Create `src/main/java/com/example/dataplatform/enums/DingtalkExportDocumentStatus.java`:

```java
package com.example.dataplatform.enums;

public enum DingtalkExportDocumentStatus {
    PENDING,
    RUNNING,
    SUCCESS,
    FAILED,
    SKIPPED
}
```

- [ ] **Step 4: Add Flyway migration**

Create `src/main/resources/db/migration/V1__create_dingtalk_export_tables.sql`:

```sql
CREATE TABLE dingtalk_export_job (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    job_id VARCHAR(64) NOT NULL UNIQUE,
    operator_id VARCHAR(128) NOT NULL,
    wiki_path VARCHAR(1024) NOT NULL,
    workspace_name VARCHAR(255) NOT NULL,
    folder_path_json TEXT NOT NULL,
    include_subfolders BOOLEAN NOT NULL DEFAULT TRUE,
    output_directory VARCHAR(1024) NOT NULL,
    status VARCHAR(32) NOT NULL,
    total_docs INT NOT NULL DEFAULT 0,
    exported_docs INT NOT NULL DEFAULT 0,
    failed_docs INT NOT NULL DEFAULT 0,
    pending_docs INT NOT NULL DEFAULT 0,
    running_docs INT NOT NULL DEFAULT 0,
    message VARCHAR(1024),
    started_at DATETIME,
    finished_at DATETIME,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    INDEX idx_dingtalk_export_job_status (status),
    INDEX idx_dingtalk_export_job_created_at (created_at)
);

CREATE TABLE dingtalk_export_document (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    job_id VARCHAR(64) NOT NULL,
    dentry_uuid VARCHAR(128) NOT NULL,
    doc_name VARCHAR(512) NOT NULL,
    source_path_json TEXT NOT NULL,
    local_path VARCHAR(1024),
    status VARCHAR(32) NOT NULL,
    retry_count INT NOT NULL DEFAULT 0,
    max_retry_count INT NOT NULL DEFAULT 0,
    dingtalk_task_id VARCHAR(128),
    error_code VARCHAR(128),
    error_message VARCHAR(1024),
    started_at DATETIME,
    finished_at DATETIME,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    INDEX idx_dingtalk_export_document_job_id (job_id),
    INDEX idx_dingtalk_export_document_status (status),
    UNIQUE KEY uk_dingtalk_export_document_job_dentry (job_id, dentry_uuid)
);
```

- [ ] **Step 5: Add entities**

Create `src/main/java/com/example/dataplatform/entity/DingtalkExportJob.java`:

```java
package com.example.dataplatform.entity;

import com.example.dataplatform.enums.DingtalkExportJobStatus;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class DingtalkExportJob {
    private Long id;
    private String jobId;
    private String operatorId;
    private String wikiPath;
    private String workspaceName;
    private String folderPathJson;
    private Boolean includeSubfolders;
    private String outputDirectory;
    private DingtalkExportJobStatus status;
    private Integer totalDocs;
    private Integer exportedDocs;
    private Integer failedDocs;
    private Integer pendingDocs;
    private Integer runningDocs;
    private String message;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
```

Create `src/main/java/com/example/dataplatform/entity/DingtalkExportDocument.java`:

```java
package com.example.dataplatform.entity;

import com.example.dataplatform.enums.DingtalkExportDocumentStatus;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class DingtalkExportDocument {
    private Long id;
    private String jobId;
    private String dentryUuid;
    private String docName;
    private String sourcePathJson;
    private String localPath;
    private DingtalkExportDocumentStatus status;
    private Integer retryCount;
    private Integer maxRetryCount;
    private String dingtalkTaskId;
    private String errorCode;
    private String errorMessage;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
```

- [ ] **Step 6: Extend `ErrorCode`**

Modify `src/main/java/com/example/dataplatform/common/exception/ErrorCode.java`:

```java
package com.example.dataplatform.common.exception;

public enum ErrorCode {
    PARAM_ERROR,
    NOT_FOUND,
    INTERNAL_ERROR,
    DINGTALK_AUTH_FAILED,
    DINGTALK_WORKSPACE_NOT_FOUND,
    DINGTALK_NODE_NOT_FOUND,
    DINGTALK_PERMISSION_DENIED,
    DINGTALK_EXPORT_FAILED,
    DINGTALK_EXPORT_TIMEOUT,
    DINGTALK_DOWNLOAD_FAILED,
    DOCX_CONVERT_FAILED,
    LOCAL_OUTPUT_PATH_INVALID,
    LOCAL_OUTPUT_WRITE_FAILED,
    EXPORT_JOB_NOT_FOUND
}
```

- [ ] **Step 7: Run test to verify it passes**

Run: `mvn -Dtest=DingtalkExportStatusTests test`

Expected: PASS.

### Task C: 大批量文档任务分批落库

**Files:**
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkMarkdownExportServiceImpl.java`
- Modify: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkMarkdownExportServiceImplTests.java`
- Modify: `src/test/java/com/example/dataplatform/dingtalk/smoke/DingtalkExportCapacitySmokeTests.java`

**Interfaces:**
- Produces: `DingtalkMarkdownExportServiceImpl` internally inserts discovered `DingtalkExportDocument` rows in batches of 500.
- Preserves: job counters use the full discovered document count.
- Preserves: `DingtalkDocumentTaskScheduler#process(...)` is invoked only after all insert batches complete.

- [x] **Step 1: Write failing service test**

Add a service test with 1200 collected documents and verify `batchInsert` is called with batches of `500`, `500`, and `200`.

- [x] **Step 2: Run red test**

Run: `E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DingtalkMarkdownExportServiceImplTests#createPersistsDiscoveredDocumentsInBatchesBeforeSchedulingExport" test`

Expected: FAIL before implementation because the service calls `batchInsert` only once.

- [x] **Step 3: Implement batched insert**

Add internal batching in `DingtalkMarkdownExportServiceImpl` with `DOCUMENT_INSERT_BATCH_SIZE = 500` and keep scheduler invocation after all batches.

- [x] **Step 4: Run smoke and full verification**

Run explicit smoke with 7000 and 10000 documents, then run full `mvn test`.

Expected: PASS; regular test suite skips smoke unless `-Dsmoke.enabled=true` is set.

### Task D: 增量同步计划与跳过未变化文档

**Files:**
- Create: `src/main/resources/db/migration/V2__create_dingtalk_document_sync_state.sql`
- Create: `src/main/java/com/example/dataplatform/dingtalk/domain/entity/DingtalkDocumentSyncState.java`
- Create: `src/main/java/com/example/dataplatform/dingtalk/domain/internal/DingtalkDocumentExportPlan.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/client/response/DingtalkNode.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/domain/internal/CollectedDingtalkDocument.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/domain/entity/DingtalkExportDocument.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentCollector.java`
- Create: `src/main/java/com/example/dataplatform/dingtalk/mapper/DingtalkDocumentSyncStateMapper.java`
- Create: `src/main/resources/mapper/DingtalkDocumentSyncStateMapper.xml`
- Create: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentIncrementalPlanner.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkMarkdownExportServiceImpl.java`
- Test: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentIncrementalPlannerTests.java`
- Test: `src/test/java/com/example/dataplatform/dingtalk/mapper/DingtalkDocumentSyncStateMapperTests.java`
- Test: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkMarkdownExportServiceImplTests.java`

**Interfaces:**
- Produces: `DingtalkDocumentSyncStateMapper#findByWorkspaceAndDentryUuid(String workspaceName, String dentryUuid)`.
- Produces: `DingtalkDocumentSyncStateMapper#upsert(DingtalkDocumentSyncState state)`.
- Produces: `DingtalkDocumentIncrementalPlanner#createPlan(String workspaceName, List<CollectedDingtalkDocument> documents): List<DingtalkDocumentExportPlan>`.
- Preserves: unchanged documents are inserted into `dingtalk_export_document` as `SKIPPED` and are not returned by `findByJobIdAndStatus(..., PENDING)`.
- Preserves: sync state is updated only for successful exported documents.

- [x] **Step 1: Write failing planner and mapper tests**

Add tests for `NEW`, `UPDATED`, and `UNCHANGED` decisions and for `dingtalk_document_sync_state` upsert/read behavior.

- [x] **Step 2: Run red tests**

Run: `E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DingtalkDocumentIncrementalPlannerTests,DingtalkDocumentSyncStateMapperTests" test`

Expected: FAIL because the sync state table, mapper, and planner do not exist.

- [x] **Step 3: Implement sync metadata model**

Add migration, entity, mapper, XML, `DingtalkNode` metadata fields, and `CollectedDingtalkDocument` metadata fields.

- [x] **Step 4: Implement planner and service integration**

Use the planner in `DingtalkMarkdownExportServiceImpl` before document rows are inserted. Insert unchanged documents with `SKIPPED`; only pending rows are scheduled. After scheduler completes, update sync state for successful documents.

- [x] **Step 5: Verify**

Run planner/mapper/service tests, explicit smoke test, and full `mvn test`.

- [ ] **Step 8: Commit**

```bash
git add src/main/resources/db/migration/V1__create_dingtalk_export_tables.sql src/main/java/com/example/dataplatform/enums src/main/java/com/example/dataplatform/entity src/main/java/com/example/dataplatform/common/exception/ErrorCode.java src/test/java/com/example/dataplatform/enums/DingtalkExportStatusTests.java
git commit -m "feat: add dingtalk export domain model"
```

---

### Task 2: 配置属性、线程池和请求/响应对象

**Files:**
- Create: `src/main/java/com/example/dataplatform/config/DingtalkExportProperties.java`
- Create: `src/main/java/com/example/dataplatform/config/DingtalkExportConfig.java`
- Modify: `src/main/resources/application.yml`
- Create: `src/main/java/com/example/dataplatform/dto/DingtalkMarkdownExportCreateRequest.java`
- Create: `src/main/java/com/example/dataplatform/vo/DingtalkMarkdownExportCreateResponse.java`
- Create: `src/main/java/com/example/dataplatform/vo/DingtalkMarkdownExportJobResponse.java`
- Test: `src/test/java/com/example/dataplatform/dto/DingtalkMarkdownExportCreateRequestValidationTests.java`

**Interfaces:**
- Produces: `DingtalkExportProperties` with `appKey`, `appSecret`, `exportConcurrency`, `exportPollIntervalSeconds`, `exportPollTimeoutSeconds`, `exportMaxRetryCount`, `tempDirectory`.
- Produces: bean named `dingtalkExportExecutor`.
- Produces: request DTO with `operatorId`, `wikiPath`, `includeSubfolders`, `outputDirectory`.

- [ ] **Step 1: Write failing validation tests**

Create `src/test/java/com/example/dataplatform/dto/DingtalkMarkdownExportCreateRequestValidationTests.java`:

```java
package com.example.dataplatform.dto;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DingtalkMarkdownExportCreateRequestValidationTests {
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void validRequestPassesValidation() {
        DingtalkMarkdownExportCreateRequest request = new DingtalkMarkdownExportCreateRequest();
        request.setOperatorId("union-id-1");
        request.setWikiPath("软件部_AI应用/版本资料/V1.4");
        request.setOutputDirectory("E:/exports/dingtalk");

        assertThat(validator.validate(request)).isEmpty();
        assertThat(request.getIncludeSubfolders()).isTrue();
    }

    @Test
    void missingRequiredFieldsFailValidation() {
        DingtalkMarkdownExportCreateRequest request = new DingtalkMarkdownExportCreateRequest();

        assertThat(validator.validate(request))
                .extracting(violation -> violation.getPropertyPath().toString())
                .contains("operatorId", "wikiPath", "outputDirectory");
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -Dtest=DingtalkMarkdownExportCreateRequestValidationTests test`

Expected: FAIL because request DTO does not exist.

- [ ] **Step 3: Add request and response DTOs**

Create `src/main/java/com/example/dataplatform/dto/DingtalkMarkdownExportCreateRequest.java`:

```java
package com.example.dataplatform.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class DingtalkMarkdownExportCreateRequest {
    @NotBlank
    private String operatorId;

    @NotBlank
    private String wikiPath;

    private Boolean includeSubfolders = true;

    @NotBlank
    private String outputDirectory;
}
```

Create `src/main/java/com/example/dataplatform/vo/DingtalkMarkdownExportCreateResponse.java`:

```java
package com.example.dataplatform.vo;

import com.example.dataplatform.enums.DingtalkExportJobStatus;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class DingtalkMarkdownExportCreateResponse {
    private String jobId;
    private DingtalkExportJobStatus status;
}
```

Create `src/main/java/com/example/dataplatform/vo/DingtalkMarkdownExportJobResponse.java`:

```java
package com.example.dataplatform.vo;

import com.example.dataplatform.enums.DingtalkExportJobStatus;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
public class DingtalkMarkdownExportJobResponse {
    private String jobId;
    private DingtalkExportJobStatus status;
    private String wikiPath;
    private String workspaceName;
    private List<String> folderPath;
    private String outputDirectory;
    private Integer totalDocs;
    private Integer exportedDocs;
    private Integer failedDocs;
    private Integer pendingDocs;
    private Integer runningDocs;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private String message;
}
```

- [ ] **Step 4: Add configuration properties and executor**

Create `src/main/java/com/example/dataplatform/config/DingtalkExportProperties.java`:

```java
package com.example.dataplatform.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "dingtalk.export")
public class DingtalkExportProperties {
    private String appKey;
    private String appSecret;
    private int exportConcurrency = 3;
    private int exportPollIntervalSeconds = 2;
    private int exportPollTimeoutSeconds = 300;
    private int exportMaxRetryCount = 0;
    private String tempDirectory = System.getProperty("java.io.tmpdir") + "/data-platform-dingtalk";
}
```

Create `src/main/java/com/example/dataplatform/config/DingtalkExportConfig.java`:

```java
package com.example.dataplatform.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

@Configuration
@EnableConfigurationProperties(DingtalkExportProperties.class)
public class DingtalkExportConfig {
    @Bean(name = "dingtalkExportExecutor")
    public Executor dingtalkExportExecutor(DingtalkExportProperties properties) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(properties.getExportConcurrency());
        executor.setMaxPoolSize(properties.getExportConcurrency());
        executor.setQueueCapacity(1000);
        executor.setThreadNamePrefix("dingtalk-export-");
        executor.initialize();
        return executor;
    }
}
```

Modify `src/main/resources/application.yml` by adding:

```yaml
dingtalk:
  export:
    app-key: ${DINGTALK_APP_KEY:}
    app-secret: ${DINGTALK_APP_SECRET:}
    export-concurrency: ${DINGTALK_EXPORT_CONCURRENCY:3}
    export-poll-interval-seconds: ${DINGTALK_EXPORT_POLL_INTERVAL_SECONDS:2}
    export-poll-timeout-seconds: ${DINGTALK_EXPORT_POLL_TIMEOUT_SECONDS:300}
    export-max-retry-count: ${DINGTALK_EXPORT_MAX_RETRY_COUNT:0}
    temp-directory: ${DINGTALK_TEMP_DIRECTORY:${java.io.tmpdir}/data-platform-dingtalk}
```

- [ ] **Step 5: Run test to verify it passes**

Run: `mvn -Dtest=DingtalkMarkdownExportCreateRequestValidationTests test`

Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add src/main/java/com/example/dataplatform/config/DingtalkExportProperties.java src/main/java/com/example/dataplatform/config/DingtalkExportConfig.java src/main/resources/application.yml src/main/java/com/example/dataplatform/dto/DingtalkMarkdownExportCreateRequest.java src/main/java/com/example/dataplatform/vo/DingtalkMarkdownExportCreateResponse.java src/main/java/com/example/dataplatform/vo/DingtalkMarkdownExportJobResponse.java src/test/java/com/example/dataplatform/dto/DingtalkMarkdownExportCreateRequestValidationTests.java
git commit -m "feat: add dingtalk export configuration and api models"
```

---

### Task 3: Wiki 路径解析与本地路径安全工具

**Files:**
- Create: `src/main/java/com/example/dataplatform/service/export/model/ParsedWikiPath.java`
- Create: `src/main/java/com/example/dataplatform/service/export/WikiPathParser.java`
- Create: `src/main/java/com/example/dataplatform/util/SafePathUtil.java`
- Test: `src/test/java/com/example/dataplatform/service/export/WikiPathParserTests.java`
- Test: `src/test/java/com/example/dataplatform/util/SafePathUtilTests.java`

**Interfaces:**
- Produces: `ParsedWikiPath(String workspaceName, List<String> folderPath)`.
- Produces: `WikiPathParser.parse(String wikiPath): ParsedWikiPath`.
- Produces: `SafePathUtil.sanitizeName(String name): String`.
- Produces: `SafePathUtil.resolveOutputRoot(String requestedOutputDirectory, String jobId): Path`.

- [ ] **Step 1: Write failing parser tests**

Create `src/test/java/com/example/dataplatform/service/export/WikiPathParserTests.java`:

```java
package com.example.dataplatform.service.export;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.service.export.model.ParsedWikiPath;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WikiPathParserTests {
    private final WikiPathParser parser = new WikiPathParser();

    @Test
    void parsesWorkspaceAndFolderPath() {
        ParsedWikiPath parsed = parser.parse("软件部_AI应用/AI应用/版本资料/V1.4");

        assertThat(parsed.workspaceName()).isEqualTo("软件部_AI应用");
        assertThat(parsed.folderPath()).containsExactly("AI应用", "版本资料", "V1.4");
    }

    @Test
    void oneSegmentPathMeansWorkspaceRoot() {
        ParsedWikiPath parsed = parser.parse("软件部_AI应用");

        assertThat(parsed.workspaceName()).isEqualTo("软件部_AI应用");
        assertThat(parsed.folderPath()).isEmpty();
    }

    @Test
    void rejectsBlankAndTraversalSegments() {
        assertThatThrownBy(() -> parser.parse(" "))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PARAM_ERROR);

        assertThatThrownBy(() -> parser.parse("软件部_AI应用/../资料"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PARAM_ERROR);
    }
}
```

- [ ] **Step 2: Write failing safe path tests**

Create `src/test/java/com/example/dataplatform/util/SafePathUtilTests.java`:

```java
package com.example.dataplatform.util;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SafePathUtilTests {
    @Test
    void sanitizesInvalidFileNameCharacters() {
        assertThat(SafePathUtil.sanitizeName("验收:报告/v1.4?")).isEqualTo("验收_报告_v1.4_");
    }

    @Test
    void resolvesOutputRootUnderRequestedDirectory() {
        Path outputRoot = SafePathUtil.resolveOutputRoot("E:/exports/dingtalk", "exp_001");

        assertThat(outputRoot.toString().replace('\\', '/')).endsWith("E:/exports/dingtalk/exp_001");
    }

    @Test
    void rejectsTraversalInOutputDirectory() {
        assertThatThrownBy(() -> SafePathUtil.resolveOutputRoot("../exports", "exp_001"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.LOCAL_OUTPUT_PATH_INVALID);
    }
}
```

- [ ] **Step 3: Run tests to verify they fail**

Run: `mvn -Dtest=WikiPathParserTests,SafePathUtilTests test`

Expected: FAIL because parser and utility classes do not exist.

- [ ] **Step 4: Implement parser**

Create `src/main/java/com/example/dataplatform/service/export/model/ParsedWikiPath.java`:

```java
package com.example.dataplatform.service.export.model;

import java.util.List;

public record ParsedWikiPath(String workspaceName, List<String> folderPath) {
}
```

Create `src/main/java/com/example/dataplatform/service/export/WikiPathParser.java`:

```java
package com.example.dataplatform.service.export;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.service.export.model.ParsedWikiPath;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

@Component
public class WikiPathParser {
    public ParsedWikiPath parse(String wikiPath) {
        if (wikiPath == null || wikiPath.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "wikiPath must not be blank");
        }

        List<String> segments = Arrays.stream(wikiPath.replace('\\', '/').split("/"))
                .map(String::trim)
                .filter(segment -> !segment.isEmpty())
                .toList();

        if (segments.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "wikiPath must contain workspace name");
        }
        if (segments.stream().anyMatch(segment -> ".".equals(segment) || "..".equals(segment))) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "wikiPath must not contain traversal segments");
        }

        return new ParsedWikiPath(segments.get(0), segments.subList(1, segments.size()));
    }
}
```

- [ ] **Step 5: Implement safe path utility**

Create `src/main/java/com/example/dataplatform/util/SafePathUtil.java`:

```java
package com.example.dataplatform.util;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;

import java.nio.file.Path;

public final class SafePathUtil {
    private SafePathUtil() {
    }

    public static String sanitizeName(String name) {
        if (name == null || name.isBlank()) {
            return "untitled";
        }
        String sanitized = name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        return sanitized.isEmpty() ? "untitled" : sanitized;
    }

    public static Path resolveOutputRoot(String requestedOutputDirectory, String jobId) {
        if (requestedOutputDirectory == null || requestedOutputDirectory.isBlank()) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID, "outputDirectory must not be blank");
        }
        Path requested = Path.of(requestedOutputDirectory).normalize();
        if (!requested.isAbsolute() || requested.toString().contains("..")) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_PATH_INVALID, "outputDirectory must be an absolute local path");
        }
        return requested.resolve(sanitizeName(jobId)).normalize();
    }
}
```

- [ ] **Step 6: Run tests to verify they pass**

Run: `mvn -Dtest=WikiPathParserTests,SafePathUtilTests test`

Expected: PASS.

- [ ] **Step 7: Commit**

```bash
git add src/main/java/com/example/dataplatform/service/export/model/ParsedWikiPath.java src/main/java/com/example/dataplatform/service/export/WikiPathParser.java src/main/java/com/example/dataplatform/util/SafePathUtil.java src/test/java/com/example/dataplatform/service/export/WikiPathParserTests.java src/test/java/com/example/dataplatform/util/SafePathUtilTests.java
git commit -m "feat: add dingtalk wiki path parsing"
```

---

### Task 4: MyBatis Mapper 和任务持久化操作

**Files:**
- Create: `src/main/java/com/example/dataplatform/mapper/DingtalkExportJobMapper.java`
- Create: `src/main/java/com/example/dataplatform/mapper/DingtalkExportDocumentMapper.java`
- Test: `src/test/java/com/example/dataplatform/mapper/DingtalkExportMapperTests.java`

**Interfaces:**
- Produces: `DingtalkExportJobMapper.insert(DingtalkExportJob job): int`.
- Produces: `DingtalkExportJobMapper.findByJobId(String jobId): DingtalkExportJob`.
- Produces: `DingtalkExportJobMapper.updateStatusAndCounts(DingtalkExportJob job): int`.
- Produces: `DingtalkExportDocumentMapper.batchInsert(List<DingtalkExportDocument> documents): int`.
- Produces: `DingtalkExportDocumentMapper.findByJobId(String jobId): List<DingtalkExportDocument>`.
- Produces: `DingtalkExportDocumentMapper.findByJobIdAndStatus(String jobId, DingtalkExportDocumentStatus status): List<DingtalkExportDocument>`.
- Produces: `DingtalkExportDocumentMapper.updateProgress(DingtalkExportDocument document): int`.

- [ ] **Step 1: Write mapper tests with H2-disabled assumption**

Use `@MybatisTest` with the project MySQL test database if available. If local MySQL is unavailable during implementation, run this test after creating a test database matching `application.yml`.

Create `src/test/java/com/example/dataplatform/mapper/DingtalkExportMapperTests.java`:

```java
package com.example.dataplatform.mapper;

import com.example.dataplatform.entity.DingtalkExportDocument;
import com.example.dataplatform.entity.DingtalkExportJob;
import com.example.dataplatform.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.enums.DingtalkExportJobStatus;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.test.autoconfigure.MybatisTest;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@MybatisTest
class DingtalkExportMapperTests {
    @Autowired
    private DingtalkExportJobMapper jobMapper;

    @Autowired
    private DingtalkExportDocumentMapper documentMapper;

    @Test
    void insertsAndReadsJobAndDocuments() {
        LocalDateTime now = LocalDateTime.now();
        DingtalkExportJob job = new DingtalkExportJob();
        job.setJobId("exp_mapper_001");
        job.setOperatorId("operator-1");
        job.setWikiPath("软件部_AI应用/版本资料");
        job.setWorkspaceName("软件部_AI应用");
        job.setFolderPathJson("[\"版本资料\"]");
        job.setIncludeSubfolders(true);
        job.setOutputDirectory("E:/exports/dingtalk/exp_mapper_001");
        job.setStatus(DingtalkExportJobStatus.PENDING);
        job.setTotalDocs(0);
        job.setExportedDocs(0);
        job.setFailedDocs(0);
        job.setPendingDocs(0);
        job.setRunningDocs(0);
        job.setCreatedAt(now);
        job.setUpdatedAt(now);

        assertThat(jobMapper.insert(job)).isEqualTo(1);
        assertThat(jobMapper.findByJobId("exp_mapper_001").getStatus()).isEqualTo(DingtalkExportJobStatus.PENDING);

        DingtalkExportDocument document = new DingtalkExportDocument();
        document.setJobId("exp_mapper_001");
        document.setDentryUuid("doc-1");
        document.setDocName("文档A");
        document.setSourcePathJson("[\"版本资料\",\"文档A\"]");
        document.setStatus(DingtalkExportDocumentStatus.PENDING);
        document.setRetryCount(0);
        document.setMaxRetryCount(0);
        document.setCreatedAt(now);
        document.setUpdatedAt(now);

        assertThat(documentMapper.batchInsert(List.of(document))).isEqualTo(1);
        assertThat(documentMapper.findByJobIdAndStatus("exp_mapper_001", DingtalkExportDocumentStatus.PENDING)).hasSize(1);
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -Dtest=DingtalkExportMapperTests test`

Expected: FAIL because mapper interfaces do not exist.

- [ ] **Step 3: Implement job mapper**

Create `src/main/java/com/example/dataplatform/mapper/DingtalkExportJobMapper.java` using annotation SQL:

```java
package com.example.dataplatform.mapper;

import com.example.dataplatform.entity.DingtalkExportJob;
import com.example.dataplatform.enums.DingtalkExportJobStatus;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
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
```

- [ ] **Step 4: Implement document mapper**

Create `src/main/java/com/example/dataplatform/mapper/DingtalkExportDocumentMapper.java`:

```java
package com.example.dataplatform.mapper;

import com.example.dataplatform.entity.DingtalkExportDocument;
import com.example.dataplatform.enums.DingtalkExportDocumentStatus;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface DingtalkExportDocumentMapper {
    @Insert("""
            <script>
            INSERT INTO dingtalk_export_document (
                job_id, dentry_uuid, doc_name, source_path_json, local_path, status,
                retry_count, max_retry_count, dingtalk_task_id, error_code, error_message,
                started_at, finished_at, created_at, updated_at
            ) VALUES
            <foreach collection='documents' item='document' separator=','>
            (
                #{document.jobId}, #{document.dentryUuid}, #{document.docName}, #{document.sourcePathJson},
                #{document.localPath}, #{document.status}, #{document.retryCount}, #{document.maxRetryCount},
                #{document.dingtalkTaskId}, #{document.errorCode}, #{document.errorMessage},
                #{document.startedAt}, #{document.finishedAt}, #{document.createdAt}, #{document.updatedAt}
            )
            </foreach>
            </script>
            """)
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
}
```

- [ ] **Step 5: Run mapper tests**

Run: `mvn -Dtest=DingtalkExportMapperTests test`

Expected: PASS when a configured test database is available. If this fails because there is no test database, record that and run the test after database initialization; do not replace it with a real DingTalk call.

- [ ] **Step 6: Commit**

```bash
git add src/main/java/com/example/dataplatform/mapper/DingtalkExportJobMapper.java src/main/java/com/example/dataplatform/mapper/DingtalkExportDocumentMapper.java src/test/java/com/example/dataplatform/mapper/DingtalkExportMapperTests.java
git commit -m "feat: add dingtalk export mappers"
```

---

### Task 5: DingTalk 客户端抽象与 Wiki 路径定位、文档收集

**Files:**
- Create: `src/main/java/com/example/dataplatform/service/dingtalk/DingtalkClient.java`
- Create: `src/main/java/com/example/dataplatform/service/dingtalk/model/DingtalkWorkspace.java`
- Create: `src/main/java/com/example/dataplatform/service/dingtalk/model/DingtalkNode.java`
- Create: `src/main/java/com/example/dataplatform/service/dingtalk/model/DingtalkNodePage.java`
- Create: `src/main/java/com/example/dataplatform/service/dingtalk/model/DingtalkExportSubmitResult.java`
- Create: `src/main/java/com/example/dataplatform/service/dingtalk/model/DingtalkExportTaskResult.java`
- Create: `src/main/java/com/example/dataplatform/service/dingtalk/impl/DingtalkHttpClient.java`
- Create: `src/main/java/com/example/dataplatform/service/export/model/ResolvedWikiFolder.java`
- Create: `src/main/java/com/example/dataplatform/service/export/model/CollectedDingtalkDocument.java`
- Create: `src/main/java/com/example/dataplatform/service/export/DingtalkWikiPathResolver.java`
- Create: `src/main/java/com/example/dataplatform/service/export/DingtalkDocumentCollector.java`
- Test: `src/test/java/com/example/dataplatform/service/export/DingtalkWikiPathResolverTests.java`
- Test: `src/test/java/com/example/dataplatform/service/export/DingtalkDocumentCollectorTests.java`

**Interfaces:**
- Produces: `DingtalkClient.listWorkspaces(String operatorId, String nextToken): DingtalkNodePage<DingtalkWorkspace>`.
- Produces: `DingtalkClient.listNodes(String operatorId, String parentNodeId, String nextToken): DingtalkNodePage<DingtalkNode>`.
- Produces: `DingtalkWikiPathResolver.resolve(String operatorId, ParsedWikiPath parsed): ResolvedWikiFolder`.
- Produces: `DingtalkDocumentCollector.collect(String operatorId, ResolvedWikiFolder folder, boolean includeSubfolders): List<CollectedDingtalkDocument>`.

- [ ] **Step 1: Write resolver test**

Create `src/test/java/com/example/dataplatform/service/export/DingtalkWikiPathResolverTests.java`:

```java
package com.example.dataplatform.service.export;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.service.dingtalk.DingtalkClient;
import com.example.dataplatform.service.dingtalk.model.DingtalkNode;
import com.example.dataplatform.service.dingtalk.model.DingtalkNodePage;
import com.example.dataplatform.service.dingtalk.model.DingtalkWorkspace;
import com.example.dataplatform.service.export.model.ParsedWikiPath;
import com.example.dataplatform.service.export.model.ResolvedWikiFolder;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DingtalkWikiPathResolverTests {
    @Test
    void resolvesFolderByWorkspaceAndPathSegments() {
        DingtalkClient client = new FakeDingtalkClient();
        DingtalkWikiPathResolver resolver = new DingtalkWikiPathResolver(client);

        ResolvedWikiFolder folder = resolver.resolve(
                "operator-1",
                new ParsedWikiPath("软件部_AI应用", List.of("AI应用", "版本资料"))
        );

        assertThat(folder.workspaceName()).isEqualTo("软件部_AI应用");
        assertThat(folder.nodeId()).isEqualTo("folder-version");
    }

    @Test
    void missingWorkspaceThrowsBusinessException() {
        DingtalkWikiPathResolver resolver = new DingtalkWikiPathResolver(new FakeDingtalkClient());

        assertThatThrownBy(() -> resolver.resolve("operator-1", new ParsedWikiPath("不存在", List.of())))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.DINGTALK_WORKSPACE_NOT_FOUND);
    }

    private static class FakeDingtalkClient implements DingtalkClient {
        @Override
        public DingtalkNodePage<DingtalkWorkspace> listWorkspaces(String operatorId, String nextToken) {
            return new DingtalkNodePage<>(List.of(new DingtalkWorkspace("workspace-1", "软件部_AI应用", "root-1")), null);
        }

        @Override
        public DingtalkNodePage<DingtalkNode> listNodes(String operatorId, String parentNodeId, String nextToken) {
            if ("root-1".equals(parentNodeId)) {
                return new DingtalkNodePage<>(List.of(new DingtalkNode("folder-ai", "AI应用", "FOLDER")), null);
            }
            if ("folder-ai".equals(parentNodeId)) {
                return new DingtalkNodePage<>(List.of(new DingtalkNode("folder-version", "版本资料", "FOLDER")), null);
            }
            return new DingtalkNodePage<>(List.of(), null);
        }
    }
}
```

- [ ] **Step 2: Write collector test**

Create `src/test/java/com/example/dataplatform/service/export/DingtalkDocumentCollectorTests.java`:

```java
package com.example.dataplatform.service.export;

import com.example.dataplatform.service.dingtalk.DingtalkClient;
import com.example.dataplatform.service.dingtalk.model.DingtalkNode;
import com.example.dataplatform.service.dingtalk.model.DingtalkNodePage;
import com.example.dataplatform.service.dingtalk.model.DingtalkWorkspace;
import com.example.dataplatform.service.export.model.CollectedDingtalkDocument;
import com.example.dataplatform.service.export.model.ResolvedWikiFolder;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DingtalkDocumentCollectorTests {
    @Test
    void recursivelyCollectsDocumentsWhenEnabled() {
        DingtalkDocumentCollector collector = new DingtalkDocumentCollector(new FakeDingtalkClient());

        List<CollectedDingtalkDocument> documents = collector.collect(
                "operator-1",
                new ResolvedWikiFolder("软件部_AI应用", List.of("版本资料"), "folder-version"),
                true
        );

        assertThat(documents).extracting(CollectedDingtalkDocument::dentryUuid)
                .containsExactly("doc-a", "doc-b");
    }

    private static class FakeDingtalkClient implements DingtalkClient {
        @Override
        public DingtalkNodePage<DingtalkWorkspace> listWorkspaces(String operatorId, String nextToken) {
            return new DingtalkNodePage<>(List.of(), null);
        }

        @Override
        public DingtalkNodePage<DingtalkNode> listNodes(String operatorId, String parentNodeId, String nextToken) {
            if ("folder-version".equals(parentNodeId)) {
                return new DingtalkNodePage<>(List.of(
                        new DingtalkNode("doc-a", "文档A", "FILE"),
                        new DingtalkNode("folder-child", "子目录", "FOLDER")
                ), null);
            }
            if ("folder-child".equals(parentNodeId)) {
                return new DingtalkNodePage<>(List.of(new DingtalkNode("doc-b", "文档B", "FILE")), null);
            }
            return new DingtalkNodePage<>(List.of(), null);
        }
    }
}
```

- [ ] **Step 3: Run tests to verify they fail**

Run: `mvn -Dtest=DingtalkWikiPathResolverTests,DingtalkDocumentCollectorTests test`

Expected: FAIL because DingTalk client models and services do not exist.

- [ ] **Step 4: Add DingTalk models and client interface**

Create the model records:

```java
package com.example.dataplatform.service.dingtalk.model;

public record DingtalkWorkspace(String workspaceId, String name, String rootNodeId) {
}
```

```java
package com.example.dataplatform.service.dingtalk.model;

public record DingtalkNode(String nodeId, String name, String type) {
    public boolean isFolder() {
        return "FOLDER".equalsIgnoreCase(type);
    }

    public boolean isFile() {
        return "FILE".equalsIgnoreCase(type);
    }
}
```

```java
package com.example.dataplatform.service.dingtalk.model;

import java.util.List;

public record DingtalkNodePage<T>(List<T> items, String nextToken) {
}
```

Create export result records:

```java
package com.example.dataplatform.service.dingtalk.model;

public record DingtalkExportSubmitResult(String taskId, String downloadUrl) {
}
```

```java
package com.example.dataplatform.service.dingtalk.model;

public record DingtalkExportTaskResult(String status, String downloadUrl, String errorMessage) {
    public boolean isSuccess() {
        return "success".equalsIgnoreCase(status);
    }

    public boolean isFailed() {
        return "failed".equalsIgnoreCase(status);
    }
}
```

Create `src/main/java/com/example/dataplatform/service/dingtalk/DingtalkClient.java`:

```java
package com.example.dataplatform.service.dingtalk;

import com.example.dataplatform.service.dingtalk.model.DingtalkExportSubmitResult;
import com.example.dataplatform.service.dingtalk.model.DingtalkExportTaskResult;
import com.example.dataplatform.service.dingtalk.model.DingtalkNode;
import com.example.dataplatform.service.dingtalk.model.DingtalkNodePage;
import com.example.dataplatform.service.dingtalk.model.DingtalkWorkspace;

import java.nio.file.Path;

public interface DingtalkClient {
    DingtalkNodePage<DingtalkWorkspace> listWorkspaces(String operatorId, String nextToken);

    DingtalkNodePage<DingtalkNode> listNodes(String operatorId, String parentNodeId, String nextToken);

    default DingtalkExportSubmitResult submitDocxExport(String operatorId, String dentryUuid) {
        throw new UnsupportedOperationException("submitDocxExport is implemented in export task");
    }

    default DingtalkExportTaskResult queryExportTask(String operatorId, String taskId) {
        throw new UnsupportedOperationException("queryExportTask is implemented in export task");
    }

    default void downloadFile(String downloadUrl, Path targetFile) {
        throw new UnsupportedOperationException("downloadFile is implemented in export task");
    }
}
```

- [ ] **Step 5: Add real HTTP client**

Create `src/main/java/com/example/dataplatform/service/dingtalk/impl/DingtalkHttpClient.java`:

```java
package com.example.dataplatform.service.dingtalk.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.DingtalkExportProperties;
import com.example.dataplatform.service.dingtalk.DingtalkClient;
import com.example.dataplatform.service.dingtalk.model.DingtalkExportSubmitResult;
import com.example.dataplatform.service.dingtalk.model.DingtalkExportTaskResult;
import com.example.dataplatform.service.dingtalk.model.DingtalkNode;
import com.example.dataplatform.service.dingtalk.model.DingtalkNodePage;
import com.example.dataplatform.service.dingtalk.model.DingtalkWorkspace;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class DingtalkHttpClient implements DingtalkClient {
    private final DingtalkExportProperties properties;
    private final RestClient restClient;
    private String cachedAccessToken;
    private Instant tokenExpiresAt = Instant.EPOCH;

    public DingtalkHttpClient(DingtalkExportProperties properties) {
        this.properties = properties;
        this.restClient = RestClient.builder()
                .baseUrl("https://api.dingtalk.com")
                .build();
    }

    @Override
    public DingtalkNodePage<DingtalkWorkspace> listWorkspaces(String operatorId, String nextToken) {
        ensureConfigured();
        String uri = "/v2.0/wiki/workspaces?operatorId=" + operatorId + "&maxResults=30&withPermissionRole=true"
                + (nextToken == null || nextToken.isBlank() ? "" : "&nextToken=" + nextToken);
        Map<String, Object> response = get(uri);
        List<Map<String, Object>> rawItems = readList(response, "workspaces", "items", "data");
        List<DingtalkWorkspace> workspaces = new ArrayList<>();
        for (Map<String, Object> item : rawItems) {
            workspaces.add(new DingtalkWorkspace(
                    readString(item, "workspaceId", "id"),
                    readString(item, "name"),
                    readString(item, "rootNodeId")
            ));
        }
        return new DingtalkNodePage<>(workspaces, readString(response, "nextToken"));
    }

    @Override
    public DingtalkNodePage<DingtalkNode> listNodes(String operatorId, String parentNodeId, String nextToken) {
        ensureConfigured();
        String uri = "/v2.0/wiki/nodes?operatorId=" + operatorId + "&parentNodeId=" + parentNodeId
                + "&maxResults=50&withPermissionRole=true"
                + (nextToken == null || nextToken.isBlank() ? "" : "&nextToken=" + nextToken);
        Map<String, Object> response = get(uri);
        List<Map<String, Object>> rawItems = readList(response, "nodes", "items", "data");
        List<DingtalkNode> nodes = new ArrayList<>();
        for (Map<String, Object> item : rawItems) {
            nodes.add(new DingtalkNode(
                    readString(item, "nodeId", "dentryUuid", "id"),
                    readString(item, "name"),
                    readString(item, "type")
            ));
        }
        return new DingtalkNodePage<>(nodes, readString(response, "nextToken"));
    }

    @Override
    public DingtalkExportSubmitResult submitDocxExport(String operatorId, String dentryUuid) {
        ensureConfigured();
        Map<String, Object> response = post("/v2.0/doc/me/export/submit", Map.of(
                "operatorId", operatorId,
                "dentryUuid", dentryUuid,
                "targetFormat", "docx"
        ));
        return new DingtalkExportSubmitResult(readString(response, "taskId"), readString(response, "downloadUrl"));
    }

    @Override
    public DingtalkExportTaskResult queryExportTask(String operatorId, String taskId) {
        ensureConfigured();
        String uri = "/v2.0/doc/me/export/task/query?operatorId=" + operatorId + "&taskId=" + taskId;
        Map<String, Object> response = get(uri);
        return new DingtalkExportTaskResult(
                readString(response, "status"),
                readString(response, "downloadUrl"),
                readString(response, "errorMessage", "message")
        );
    }

    @Override
    public void downloadFile(String downloadUrl, Path targetFile) {
        try {
            byte[] bytes = RestClient.create()
                    .get()
                    .uri(URI.create(downloadUrl))
                    .retrieve()
                    .body(byte[].class);
            Files.createDirectories(targetFile.getParent());
            Files.write(targetFile, bytes == null ? new byte[0] : bytes);
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.DINGTALK_DOWNLOAD_FAILED, "下载 DOCX 失败：" + exception.getMessage());
        }
    }

    private void ensureConfigured() {
        if (properties.getAppKey() == null || properties.getAppKey().isBlank()
                || properties.getAppSecret() == null || properties.getAppSecret().isBlank()) {
            throw new BusinessException(ErrorCode.DINGTALK_AUTH_FAILED, "DingTalk app key and secret must be configured");
        }
    }

    private String accessToken() {
        if (cachedAccessToken != null && Instant.now().isBefore(tokenExpiresAt.minusSeconds(60))) {
            return cachedAccessToken;
        }
        Map<String, Object> response = restClient.post()
                .uri("/v1.0/oauth2/accessToken")
                .body(Map.of("appKey", properties.getAppKey(), "appSecret", properties.getAppSecret()))
                .retrieve()
                .body(Map.class);
        cachedAccessToken = readString(response, "accessToken");
        Object expireIn = response == null ? null : response.get("expireIn");
        long seconds = expireIn instanceof Number number ? number.longValue() : 7200L;
        tokenExpiresAt = Instant.now().plusSeconds(seconds);
        return cachedAccessToken;
    }

    private Map<String, Object> get(String uri) {
        return restClient.get()
                .uri(uri)
                .header("x-acs-dingtalk-access-token", accessToken())
                .retrieve()
                .body(Map.class);
    }

    private Map<String, Object> post(String uri, Map<String, Object> body) {
        return restClient.post()
                .uri(uri)
                .header("x-acs-dingtalk-access-token", accessToken())
                .body(body)
                .retrieve()
                .body(Map.class);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> readList(Map<String, Object> source, String... keys) {
        if (source == null) {
            return List.of();
        }
        for (String key : keys) {
            Object value = source.get(key);
            if (value instanceof List<?> list) {
                return (List<Map<String, Object>>) list;
            }
        }
        return List.of();
    }

    private String readString(Map<String, Object> source, String... keys) {
        if (source == null) {
            return null;
        }
        for (String key : keys) {
            Object value = source.get(key);
            if (value != null) {
                return value.toString();
            }
        }
        return null;
    }
}
```

This implementation intentionally accepts several response field aliases, because DingTalk list-style APIs may wrap collections as `workspaces`, `nodes`, `items`, or `data` depending on endpoint projection. If a real response shape differs, adjust only this client and its tests; service boundaries stay unchanged.

- [ ] **Step 6: Implement resolver and collector**

Create `ResolvedWikiFolder`, `CollectedDingtalkDocument`, `DingtalkWikiPathResolver`, and `DingtalkDocumentCollector`:

```java
package com.example.dataplatform.service.export.model;

import java.util.List;

public record ResolvedWikiFolder(String workspaceName, List<String> folderPath, String nodeId) {
}
```

```java
package com.example.dataplatform.service.export.model;

import java.util.List;

public record CollectedDingtalkDocument(String dentryUuid, String name, List<String> sourcePath) {
}
```

```java
package com.example.dataplatform.service.export;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.service.dingtalk.DingtalkClient;
import com.example.dataplatform.service.dingtalk.model.DingtalkNode;
import com.example.dataplatform.service.dingtalk.model.DingtalkWorkspace;
import com.example.dataplatform.service.export.model.ParsedWikiPath;
import com.example.dataplatform.service.export.model.ResolvedWikiFolder;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class DingtalkWikiPathResolver {
    private final DingtalkClient dingtalkClient;

    public DingtalkWikiPathResolver(DingtalkClient dingtalkClient) {
        this.dingtalkClient = dingtalkClient;
    }

    public ResolvedWikiFolder resolve(String operatorId, ParsedWikiPath parsed) {
        DingtalkWorkspace workspace = findWorkspace(operatorId, parsed.workspaceName());
        String currentNodeId = workspace.rootNodeId();
        for (String segment : parsed.folderPath()) {
            currentNodeId = findChildFolder(operatorId, currentNodeId, segment).nodeId();
        }
        return new ResolvedWikiFolder(workspace.name(), parsed.folderPath(), currentNodeId);
    }

    private DingtalkWorkspace findWorkspace(String operatorId, String workspaceName) {
        String nextToken = null;
        do {
            var page = dingtalkClient.listWorkspaces(operatorId, nextToken);
            for (DingtalkWorkspace workspace : page.items()) {
                if (workspace.name().equals(workspaceName)) {
                    return workspace;
                }
            }
            nextToken = page.nextToken();
        } while (nextToken != null && !nextToken.isBlank());
        throw new BusinessException(ErrorCode.DINGTALK_WORKSPACE_NOT_FOUND, "未找到知识库：" + workspaceName);
    }

    private DingtalkNode findChildFolder(String operatorId, String parentNodeId, String segment) {
        String nextToken = null;
        do {
            var page = dingtalkClient.listNodes(operatorId, parentNodeId, nextToken);
            for (DingtalkNode node : page.items()) {
                if (node.isFolder() && node.name().equals(segment)) {
                    return node;
                }
            }
            nextToken = page.nextToken();
        } while (nextToken != null && !nextToken.isBlank());
        throw new BusinessException(ErrorCode.DINGTALK_NODE_NOT_FOUND, "未找到路径节点：" + segment);
    }
}
```

```java
package com.example.dataplatform.service.export;

import com.example.dataplatform.service.dingtalk.DingtalkClient;
import com.example.dataplatform.service.dingtalk.model.DingtalkNode;
import com.example.dataplatform.service.export.model.CollectedDingtalkDocument;
import com.example.dataplatform.service.export.model.ResolvedWikiFolder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class DingtalkDocumentCollector {
    private final DingtalkClient dingtalkClient;

    public DingtalkDocumentCollector(DingtalkClient dingtalkClient) {
        this.dingtalkClient = dingtalkClient;
    }

    public List<CollectedDingtalkDocument> collect(String operatorId, ResolvedWikiFolder folder, boolean includeSubfolders) {
        List<CollectedDingtalkDocument> documents = new ArrayList<>();
        collectUnder(operatorId, folder.nodeId(), folder.folderPath(), includeSubfolders, documents);
        return documents;
    }

    private void collectUnder(String operatorId, String parentNodeId, List<String> currentPath,
                              boolean includeSubfolders, List<CollectedDingtalkDocument> documents) {
        String nextToken = null;
        do {
            var page = dingtalkClient.listNodes(operatorId, parentNodeId, nextToken);
            for (DingtalkNode node : page.items()) {
                List<String> nodePath = new ArrayList<>(currentPath);
                nodePath.add(node.name());
                if (node.isFile()) {
                    documents.add(new CollectedDingtalkDocument(node.nodeId(), node.name(), nodePath));
                } else if (node.isFolder() && includeSubfolders) {
                    collectUnder(operatorId, node.nodeId(), nodePath, true, documents);
                }
            }
            nextToken = page.nextToken();
        } while (nextToken != null && !nextToken.isBlank());
    }
}
```

- [ ] **Step 7: Run tests to verify they pass**

Run: `mvn -Dtest=DingtalkWikiPathResolverTests,DingtalkDocumentCollectorTests test`

Expected: PASS.

- [ ] **Step 8: Commit**

```bash
git add src/main/java/com/example/dataplatform/service/dingtalk src/main/java/com/example/dataplatform/service/export/model/ResolvedWikiFolder.java src/main/java/com/example/dataplatform/service/export/model/CollectedDingtalkDocument.java src/main/java/com/example/dataplatform/service/export/DingtalkWikiPathResolver.java src/main/java/com/example/dataplatform/service/export/DingtalkDocumentCollector.java src/test/java/com/example/dataplatform/service/export/DingtalkWikiPathResolverTests.java src/test/java/com/example/dataplatform/service/export/DingtalkDocumentCollectorTests.java
git commit -m "feat: add dingtalk wiki discovery services"
```

---

### Task 6: DOCX 转 Markdown 和本地输出写入

**Files:**
- Create: `src/main/java/com/example/dataplatform/service/export/DocxToMarkdownConverter.java`
- Create: `src/main/java/com/example/dataplatform/service/export/model/MarkdownConversionResult.java`
- Create: `src/main/java/com/example/dataplatform/service/export/impl/SimpleDocxToMarkdownConverter.java`
- Create: `src/main/java/com/example/dataplatform/service/export/LocalExportWriter.java`
- Test: `src/test/java/com/example/dataplatform/service/export/LocalExportWriterTests.java`

**Interfaces:**
- Produces: `DocxToMarkdownConverter.convert(Path docxFile, Path documentOutputDirectory, String docName, String dentryUuid): MarkdownConversionResult`.
- Produces: `LocalExportWriter.writeDocument(...)` that creates `README.md`, `manifest.json`, and `assets/`.

- [ ] **Step 1: Write failing writer test**

Create `src/test/java/com/example/dataplatform/service/export/LocalExportWriterTests.java`:

```java
package com.example.dataplatform.service.export;

import com.example.dataplatform.service.export.model.MarkdownConversionResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LocalExportWriterTests {
    @TempDir
    Path tempDir;

    @Test
    void writesReadmeAndManifestUnderSanitizedPath() throws Exception {
        LocalExportWriter writer = new LocalExportWriter();
        Path documentDirectory = writer.resolveDocumentDirectory(tempDir, List.of("版本资料", "验收:报告"));
        MarkdownConversionResult result = new MarkdownConversionResult("# 验收报告\n", 0, List.of());

        writer.writeDocument(documentDirectory, "验收:报告", "doc-1", result);

        assertThat(Files.exists(documentDirectory.resolve("README.md"))).isTrue();
        assertThat(Files.readString(documentDirectory.resolve("README.md"))).contains("# 验收报告");
        assertThat(Files.exists(documentDirectory.resolve("manifest.json"))).isTrue();
        assertThat(documentDirectory.toString()).contains("验收_报告");
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -Dtest=LocalExportWriterTests test`

Expected: FAIL because conversion result and writer do not exist.

- [ ] **Step 3: Add converter interface and result**

Create `src/main/java/com/example/dataplatform/service/export/model/MarkdownConversionResult.java`:

```java
package com.example.dataplatform.service.export.model;

import java.util.List;

public record MarkdownConversionResult(String markdown, int imagesExtracted, List<String> warnings) {
}
```

Create `src/main/java/com/example/dataplatform/service/export/DocxToMarkdownConverter.java`:

```java
package com.example.dataplatform.service.export;

import com.example.dataplatform.service.export.model.MarkdownConversionResult;

import java.nio.file.Path;

public interface DocxToMarkdownConverter {
    MarkdownConversionResult convert(Path docxFile, Path documentOutputDirectory, String docName, String dentryUuid);
}
```

- [ ] **Step 4: Add simple DOCX converter**

Create `src/main/java/com/example/dataplatform/service/export/impl/SimpleDocxToMarkdownConverter.java`:

```java
package com.example.dataplatform.service.export.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.service.export.DocxToMarkdownConverter;
import com.example.dataplatform.service.export.model.MarkdownConversionResult;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Component
public class SimpleDocxToMarkdownConverter implements DocxToMarkdownConverter {
    @Override
    public MarkdownConversionResult convert(Path docxFile, Path documentOutputDirectory, String docName, String dentryUuid) {
        try {
            Files.createDirectories(documentOutputDirectory.resolve("assets"));
            List<String> warnings = new ArrayList<>();
            int imageCount = extractImages(docxFile, documentOutputDirectory.resolve("assets"));
            String markdown = "# " + docName + System.lineSeparator()
                    + System.lineSeparator()
                    + "> 本文档由 DOCX 导出转换生成。第一版转换器保留标题和图片资源，复杂正文结构将在后续增强。"
                    + System.lineSeparator();
            if (imageCount == 0) {
                warnings.add("DOCX 中未发现图片资源");
            }
            return new MarkdownConversionResult(markdown, imageCount, warnings);
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.DOCX_CONVERT_FAILED, "DOCX 转 Markdown 失败：" + exception.getMessage());
        }
    }

    private int extractImages(Path docxFile, Path assetsDirectory) throws Exception {
        int count = 0;
        try (InputStream inputStream = Files.newInputStream(docxFile);
             ZipInputStream zipInputStream = new ZipInputStream(inputStream)) {
            ZipEntry entry;
            while ((entry = zipInputStream.getNextEntry()) != null) {
                if (!entry.isDirectory() && entry.getName().startsWith("word/media/")) {
                    count++;
                    String extension = extensionOf(entry.getName());
                    Path target = assetsDirectory.resolve(String.format("image-%02d%s", count, extension));
                    Files.copy(zipInputStream, target);
                }
            }
        }
        return count;
    }

    private String extensionOf(String name) {
        int index = name.lastIndexOf('.');
        return index >= 0 ? name.substring(index) : ".bin";
    }
}
```

- [ ] **Step 5: Add local writer**

Create `src/main/java/com/example/dataplatform/service/export/LocalExportWriter.java`:

```java
package com.example.dataplatform.service.export;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.service.export.model.MarkdownConversionResult;
import com.example.dataplatform.util.SafePathUtil;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

@Component
public class LocalExportWriter {
    public Path resolveDocumentDirectory(Path jobOutputRoot, List<String> sourcePath) {
        Path current = jobOutputRoot;
        for (String segment : sourcePath) {
            current = current.resolve(SafePathUtil.sanitizeName(segment));
        }
        return current.normalize();
    }

    public void writeDocument(Path documentDirectory, String docName, String dentryUuid, MarkdownConversionResult result) {
        try {
            Files.createDirectories(documentDirectory.resolve("assets"));
            Files.writeString(documentDirectory.resolve("README.md"), result.markdown());
            String manifest = """
                    {
                      "docName": "%s",
                      "dentryUuid": "%s",
                      "sourceExportFormat": "docx",
                      "outputFormat": "markdown-assets",
                      "status": "SUCCESS",
                      "imagesExtracted": %d,
                      "warnings": %s
                    }
                    """.formatted(escapeJson(docName), escapeJson(dentryUuid), result.imagesExtracted(), toJsonArray(result.warnings()));
            Files.writeString(documentDirectory.resolve("manifest.json"), manifest);
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.LOCAL_OUTPUT_WRITE_FAILED, "写入本地导出文件失败：" + exception.getMessage());
        }
    }

    private String escapeJson(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private String toJsonArray(List<String> values) {
        return "[" + values.stream()
                .map(value -> "\"" + escapeJson(value) + "\"")
                .reduce((left, right) -> left + "," + right)
                .orElse("") + "]";
    }
}
```

- [ ] **Step 6: Run test to verify it passes**

Run: `mvn -Dtest=LocalExportWriterTests test`

Expected: PASS.

- [ ] **Step 7: Commit**

```bash
git add src/main/java/com/example/dataplatform/service/export/DocxToMarkdownConverter.java src/main/java/com/example/dataplatform/service/export/model/MarkdownConversionResult.java src/main/java/com/example/dataplatform/service/export/impl/SimpleDocxToMarkdownConverter.java src/main/java/com/example/dataplatform/service/export/LocalExportWriter.java src/test/java/com/example/dataplatform/service/export/LocalExportWriterTests.java
git commit -m "feat: add local markdown export writer"
```

---

### Task 7: 单文档导出工作器与并发调度

**Files:**
- Create: `src/main/java/com/example/dataplatform/service/export/DingtalkDocumentExportWorker.java`
- Create: `src/main/java/com/example/dataplatform/service/export/DingtalkDocumentTaskScheduler.java`
- Test: `src/test/java/com/example/dataplatform/service/export/DingtalkDocumentExportWorkerTests.java`

**Interfaces:**
- Produces: `DingtalkDocumentExportWorker.exportDocument(String operatorId, DingtalkExportDocument document, Path jobOutputRoot): DingtalkExportDocument`.
- Produces: `DingtalkDocumentTaskScheduler.process(String operatorId, String jobId, Path jobOutputRoot): void`.

- [ ] **Step 1: Write failing worker test**

Create `src/test/java/com/example/dataplatform/service/export/DingtalkDocumentExportWorkerTests.java`:

```java
package com.example.dataplatform.service.export;

import com.example.dataplatform.entity.DingtalkExportDocument;
import com.example.dataplatform.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.service.dingtalk.DingtalkClient;
import com.example.dataplatform.service.dingtalk.model.DingtalkExportSubmitResult;
import com.example.dataplatform.service.dingtalk.model.DingtalkExportTaskResult;
import com.example.dataplatform.service.export.model.MarkdownConversionResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DingtalkDocumentExportWorkerTests {
    @TempDir
    Path tempDir;

    @Test
    void exportsSingleDocumentToSuccess() throws Exception {
        DingtalkExportDocument document = new DingtalkExportDocument();
        document.setId(1L);
        document.setJobId("exp_001");
        document.setDentryUuid("doc-1");
        document.setDocName("文档A");
        document.setSourcePathJson("[\"版本资料\",\"文档A\"]");
        document.setStatus(DingtalkExportDocumentStatus.PENDING);

        DingtalkDocumentExportWorker worker = new DingtalkDocumentExportWorker(
                new FakeDingtalkClient(),
                (docxFile, documentOutputDirectory, docName, dentryUuid) -> new MarkdownConversionResult("# 文档A\n", 0, List.of()),
                new LocalExportWriter(),
                Duration.ofMillis(1),
                Duration.ofMillis(50)
        );

        DingtalkExportDocument result = worker.exportDocument("operator-1", document, tempDir);

        assertThat(result.getStatus()).isEqualTo(DingtalkExportDocumentStatus.SUCCESS);
        assertThat(result.getDingtalkTaskId()).isEqualTo("task-1");
        assertThat(Files.exists(Path.of(result.getLocalPath()).resolve("README.md"))).isTrue();
    }

    private static class FakeDingtalkClient implements DingtalkClient {
        @Override
        public com.example.dataplatform.service.dingtalk.model.DingtalkNodePage<com.example.dataplatform.service.dingtalk.model.DingtalkWorkspace> listWorkspaces(String operatorId, String nextToken) {
            return new com.example.dataplatform.service.dingtalk.model.DingtalkNodePage<>(List.of(), null);
        }

        @Override
        public com.example.dataplatform.service.dingtalk.model.DingtalkNodePage<com.example.dataplatform.service.dingtalk.model.DingtalkNode> listNodes(String operatorId, String parentNodeId, String nextToken) {
            return new com.example.dataplatform.service.dingtalk.model.DingtalkNodePage<>(List.of(), null);
        }

        @Override
        public DingtalkExportSubmitResult submitDocxExport(String operatorId, String dentryUuid) {
            return new DingtalkExportSubmitResult("task-1", null);
        }

        @Override
        public DingtalkExportTaskResult queryExportTask(String operatorId, String taskId) {
            return new DingtalkExportTaskResult("success", "https://example.test/docx", null);
        }

        @Override
        public void downloadFile(String downloadUrl, Path targetFile) {
            try {
                Files.write(targetFile, new byte[]{'P', 'K', 3, 4});
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -Dtest=DingtalkDocumentExportWorkerTests test`

Expected: FAIL because worker does not exist.

- [ ] **Step 3: Implement worker**

Create `src/main/java/com/example/dataplatform/service/export/DingtalkDocumentExportWorker.java`:

```java
package com.example.dataplatform.service.export;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.entity.DingtalkExportDocument;
import com.example.dataplatform.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.service.dingtalk.DingtalkClient;
import com.example.dataplatform.service.dingtalk.model.DingtalkExportTaskResult;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

@Component
public class DingtalkDocumentExportWorker {
    private final DingtalkClient dingtalkClient;
    private final DocxToMarkdownConverter converter;
    private final LocalExportWriter writer;
    private final Duration pollInterval;
    private final Duration pollTimeout;

    public DingtalkDocumentExportWorker(DingtalkClient dingtalkClient,
                                        DocxToMarkdownConverter converter,
                                        LocalExportWriter writer,
                                        com.example.dataplatform.config.DingtalkExportProperties properties) {
        this(dingtalkClient, converter, writer,
                Duration.ofSeconds(properties.getExportPollIntervalSeconds()),
                Duration.ofSeconds(properties.getExportPollTimeoutSeconds()));
    }

    DingtalkDocumentExportWorker(DingtalkClient dingtalkClient, DocxToMarkdownConverter converter,
                                 LocalExportWriter writer, Duration pollInterval, Duration pollTimeout) {
        this.dingtalkClient = dingtalkClient;
        this.converter = converter;
        this.writer = writer;
        this.pollInterval = pollInterval;
        this.pollTimeout = pollTimeout;
    }

    public DingtalkExportDocument exportDocument(String operatorId, DingtalkExportDocument document, Path jobOutputRoot) {
        document.setStatus(DingtalkExportDocumentStatus.RUNNING);
        document.setStartedAt(LocalDateTime.now());
        try {
            var submitResult = dingtalkClient.submitDocxExport(operatorId, document.getDentryUuid());
            document.setDingtalkTaskId(submitResult.taskId());
            String downloadUrl = submitResult.downloadUrl() != null ? submitResult.downloadUrl() : waitForDownloadUrl(operatorId, document);
            Path tempDocx = Files.createTempFile("dingtalk-", ".docx");
            dingtalkClient.downloadFile(downloadUrl, tempDocx);
            Path documentDirectory = writer.resolveDocumentDirectory(jobOutputRoot, parseSourcePath(document.getSourcePathJson(), document.getDocName()));
            var conversion = converter.convert(tempDocx, documentDirectory, document.getDocName(), document.getDentryUuid());
            writer.writeDocument(documentDirectory, document.getDocName(), document.getDentryUuid(), conversion);
            document.setLocalPath(documentDirectory.toString());
            document.setStatus(DingtalkExportDocumentStatus.SUCCESS);
            document.setFinishedAt(LocalDateTime.now());
            return document;
        } catch (Exception exception) {
            document.setStatus(DingtalkExportDocumentStatus.FAILED);
            document.setErrorCode(exception instanceof BusinessException businessException
                    ? businessException.getErrorCode().name()
                    : ErrorCode.DINGTALK_EXPORT_FAILED.name());
            document.setErrorMessage(exception.getMessage());
            document.setFinishedAt(LocalDateTime.now());
            return document;
        }
    }

    private String waitForDownloadUrl(String operatorId, DingtalkExportDocument document) throws InterruptedException {
        long deadline = System.nanoTime() + pollTimeout.toNanos();
        while (System.nanoTime() < deadline) {
            DingtalkExportTaskResult result = dingtalkClient.queryExportTask(operatorId, document.getDingtalkTaskId());
            if (result.isSuccess()) {
                return result.downloadUrl();
            }
            if (result.isFailed()) {
                throw new BusinessException(ErrorCode.DINGTALK_EXPORT_FAILED, result.errorMessage());
            }
            Thread.sleep(pollInterval.toMillis());
        }
        throw new BusinessException(ErrorCode.DINGTALK_EXPORT_TIMEOUT, "钉钉导出任务超时：" + document.getDingtalkTaskId());
    }

    private List<String> parseSourcePath(String sourcePathJson, String fallbackDocName) {
        if (sourcePathJson == null || sourcePathJson.isBlank()) {
            return List.of(fallbackDocName);
        }
        String trimmed = sourcePathJson.trim();
        if (!trimmed.startsWith("[") || !trimmed.endsWith("]")) {
            return List.of(fallbackDocName);
        }
        String body = trimmed.substring(1, trimmed.length() - 1).trim();
        if (body.isEmpty()) {
            return List.of(fallbackDocName);
        }
        return java.util.Arrays.stream(body.split(","))
                .map(value -> value.trim().replaceAll("^\\\"|\\\"$", ""))
                .filter(value -> !value.isBlank())
                .toList();
    }
}
```

- [ ] **Step 4: Implement scheduler**

Create `src/main/java/com/example/dataplatform/service/export/DingtalkDocumentTaskScheduler.java`:

```java
package com.example.dataplatform.service.export;

import com.example.dataplatform.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.mapper.DingtalkExportDocumentMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@Component
public class DingtalkDocumentTaskScheduler {
    private final DingtalkExportDocumentMapper documentMapper;
    private final DingtalkDocumentExportWorker worker;
    private final Executor executor;

    public DingtalkDocumentTaskScheduler(DingtalkExportDocumentMapper documentMapper,
                                         DingtalkDocumentExportWorker worker,
                                         @Qualifier("dingtalkExportExecutor") Executor executor) {
        this.documentMapper = documentMapper;
        this.worker = worker;
        this.executor = executor;
    }

    public void process(String operatorId, String jobId, Path jobOutputRoot) {
        var pendingDocuments = documentMapper.findByJobIdAndStatus(jobId, DingtalkExportDocumentStatus.PENDING);
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (var document : pendingDocuments) {
            futures.add(CompletableFuture.runAsync(() -> {
                document.setUpdatedAt(LocalDateTime.now());
                documentMapper.updateProgress(document);
                var result = worker.exportDocument(operatorId, document, jobOutputRoot);
                result.setUpdatedAt(LocalDateTime.now());
                documentMapper.updateProgress(result);
            }, executor));
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
    }
}
```

- [ ] **Step 5: Run test to verify it passes**

Run: `mvn -Dtest=DingtalkDocumentExportWorkerTests test`

Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add src/main/java/com/example/dataplatform/service/export/DingtalkDocumentExportWorker.java src/main/java/com/example/dataplatform/service/export/DingtalkDocumentTaskScheduler.java src/test/java/com/example/dataplatform/service/export/DingtalkDocumentExportWorkerTests.java
git commit -m "feat: add dingtalk document export worker"
```

---

### Task 8: 导出任务编排 Service 和 REST Controller

**Files:**
- Create: `src/main/java/com/example/dataplatform/service/DingtalkMarkdownExportService.java`
- Create: `src/main/java/com/example/dataplatform/service/impl/DingtalkMarkdownExportServiceImpl.java`
- Create: `src/main/java/com/example/dataplatform/controller/DingtalkMarkdownExportController.java`
- Test: `src/test/java/com/example/dataplatform/controller/DingtalkMarkdownExportControllerTests.java`

**Interfaces:**
- Produces: `DingtalkMarkdownExportService.create(DingtalkMarkdownExportCreateRequest request): DingtalkMarkdownExportCreateResponse`.
- Produces: `DingtalkMarkdownExportService.get(String jobId): DingtalkMarkdownExportJobResponse`.
- Produces: `POST /api/dingtalk/markdown-exports`.
- Produces: `GET /api/dingtalk/markdown-exports/{jobId}`.

- [ ] **Step 1: Write failing controller test**

Create `src/test/java/com/example/dataplatform/controller/DingtalkMarkdownExportControllerTests.java`:

```java
package com.example.dataplatform.controller;

import com.example.dataplatform.enums.DingtalkExportJobStatus;
import com.example.dataplatform.service.DingtalkMarkdownExportService;
import com.example.dataplatform.vo.DingtalkMarkdownExportCreateResponse;
import com.example.dataplatform.vo.DingtalkMarkdownExportJobResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DingtalkMarkdownExportController.class)
class DingtalkMarkdownExportControllerTests {
    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private DingtalkMarkdownExportService exportService;

    @Test
    void createsExportJob() throws Exception {
        when(exportService.create(any())).thenReturn(new DingtalkMarkdownExportCreateResponse("exp_001", DingtalkExportJobStatus.PENDING));

        mockMvc.perform(post("/api/dingtalk/markdown-exports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "operatorId": "operator-1",
                                  "wikiPath": "软件部_AI应用/版本资料",
                                  "outputDirectory": "E:/exports/dingtalk"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value("exp_001"))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void getsExportJob() throws Exception {
        DingtalkMarkdownExportJobResponse response = new DingtalkMarkdownExportJobResponse();
        response.setJobId("exp_001");
        response.setStatus(DingtalkExportJobStatus.SUCCESS);
        response.setTotalDocs(2);
        response.setExportedDocs(2);
        response.setFailedDocs(0);
        when(exportService.get("exp_001")).thenReturn(response);

        mockMvc.perform(get("/api/dingtalk/markdown-exports/exp_001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value("exp_001"))
                .andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.totalDocs").value(2));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -Dtest=DingtalkMarkdownExportControllerTests test`

Expected: FAIL because service and controller do not exist.

- [ ] **Step 3: Add service interface**

Create `src/main/java/com/example/dataplatform/service/DingtalkMarkdownExportService.java`:

```java
package com.example.dataplatform.service;

import com.example.dataplatform.dto.DingtalkMarkdownExportCreateRequest;
import com.example.dataplatform.vo.DingtalkMarkdownExportCreateResponse;
import com.example.dataplatform.vo.DingtalkMarkdownExportJobResponse;

public interface DingtalkMarkdownExportService {
    DingtalkMarkdownExportCreateResponse create(DingtalkMarkdownExportCreateRequest request);

    DingtalkMarkdownExportJobResponse get(String jobId);
}
```

- [ ] **Step 4: Add controller**

Create `src/main/java/com/example/dataplatform/controller/DingtalkMarkdownExportController.java`:

```java
package com.example.dataplatform.controller;

import com.example.dataplatform.dto.DingtalkMarkdownExportCreateRequest;
import com.example.dataplatform.service.DingtalkMarkdownExportService;
import com.example.dataplatform.vo.DingtalkMarkdownExportCreateResponse;
import com.example.dataplatform.vo.DingtalkMarkdownExportJobResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/dingtalk/markdown-exports")
public class DingtalkMarkdownExportController {
    private final DingtalkMarkdownExportService exportService;

    public DingtalkMarkdownExportController(DingtalkMarkdownExportService exportService) {
        this.exportService = exportService;
    }

    @PostMapping
    public DingtalkMarkdownExportCreateResponse create(@Valid @RequestBody DingtalkMarkdownExportCreateRequest request) {
        return exportService.create(request);
    }

    @GetMapping("/{jobId}")
    public DingtalkMarkdownExportJobResponse get(@PathVariable String jobId) {
        return exportService.get(jobId);
    }
}
```

- [ ] **Step 5: Add service implementation**

Create `src/main/java/com/example/dataplatform/service/impl/DingtalkMarkdownExportServiceImpl.java`. The implementation should:

1. Generate `jobId` using `exp_yyyyMMddHHmmss_<6 random chars>`.
2. Parse `wikiPath`.
3. Resolve `outputRoot` with `SafePathUtil.resolveOutputRoot`.
4. Insert `DingtalkExportJob` with `PENDING`.
5. Start a background `CompletableFuture.runAsync`.
6. In the background task, resolve DingTalk folder, collect documents, insert `DingtalkExportDocument` rows, run scheduler, recount document statuses, and update final job status.
7. `get(jobId)` loads job by mapper and maps to response; missing job throws `EXPORT_JOB_NOT_FOUND`.

Use this skeleton:

```java
package com.example.dataplatform.service.impl;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.dto.DingtalkMarkdownExportCreateRequest;
import com.example.dataplatform.entity.DingtalkExportDocument;
import com.example.dataplatform.entity.DingtalkExportJob;
import com.example.dataplatform.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.enums.DingtalkExportJobStatus;
import com.example.dataplatform.mapper.DingtalkExportDocumentMapper;
import com.example.dataplatform.mapper.DingtalkExportJobMapper;
import com.example.dataplatform.service.DingtalkMarkdownExportService;
import com.example.dataplatform.service.export.DingtalkDocumentCollector;
import com.example.dataplatform.service.export.DingtalkDocumentTaskScheduler;
import com.example.dataplatform.service.export.DingtalkWikiPathResolver;
import com.example.dataplatform.service.export.WikiPathParser;
import com.example.dataplatform.util.SafePathUtil;
import com.example.dataplatform.vo.DingtalkMarkdownExportCreateResponse;
import com.example.dataplatform.vo.DingtalkMarkdownExportJobResponse;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@Service
public class DingtalkMarkdownExportServiceImpl implements DingtalkMarkdownExportService {
    private final DingtalkExportJobMapper jobMapper;
    private final DingtalkExportDocumentMapper documentMapper;
    private final WikiPathParser pathParser;
    private final DingtalkWikiPathResolver pathResolver;
    private final DingtalkDocumentCollector documentCollector;
    private final DingtalkDocumentTaskScheduler taskScheduler;

    public DingtalkMarkdownExportServiceImpl(DingtalkExportJobMapper jobMapper,
                                             DingtalkExportDocumentMapper documentMapper,
                                             WikiPathParser pathParser,
                                             DingtalkWikiPathResolver pathResolver,
                                             DingtalkDocumentCollector documentCollector,
                                             DingtalkDocumentTaskScheduler taskScheduler) {
        this.jobMapper = jobMapper;
        this.documentMapper = documentMapper;
        this.pathParser = pathParser;
        this.pathResolver = pathResolver;
        this.documentCollector = documentCollector;
        this.taskScheduler = taskScheduler;
    }

    @Override
    public DingtalkMarkdownExportCreateResponse create(DingtalkMarkdownExportCreateRequest request) {
        var parsed = pathParser.parse(request.getWikiPath());
        String jobId = newJobId();
        Path outputRoot = SafePathUtil.resolveOutputRoot(request.getOutputDirectory(), jobId);
        LocalDateTime now = LocalDateTime.now();

        DingtalkExportJob job = new DingtalkExportJob();
        job.setJobId(jobId);
        job.setOperatorId(request.getOperatorId());
        job.setWikiPath(request.getWikiPath());
        job.setWorkspaceName(parsed.workspaceName());
        job.setFolderPathJson(toJsonArray(parsed.folderPath()));
        job.setIncludeSubfolders(request.getIncludeSubfolders() == null || request.getIncludeSubfolders());
        job.setOutputDirectory(outputRoot.toString());
        job.setStatus(DingtalkExportJobStatus.PENDING);
        job.setTotalDocs(0);
        job.setExportedDocs(0);
        job.setFailedDocs(0);
        job.setPendingDocs(0);
        job.setRunningDocs(0);
        job.setMessage("Export job created");
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        jobMapper.insert(job);

        CompletableFuture.runAsync(() -> runJob(jobId));
        return new DingtalkMarkdownExportCreateResponse(jobId, DingtalkExportJobStatus.PENDING);
    }

    @Override
    public DingtalkMarkdownExportJobResponse get(String jobId) {
        DingtalkExportJob job = jobMapper.findByJobId(jobId);
        if (job == null) {
            throw new BusinessException(ErrorCode.EXPORT_JOB_NOT_FOUND, "导出任务不存在：" + jobId);
        }
        DingtalkMarkdownExportJobResponse response = new DingtalkMarkdownExportJobResponse();
        response.setJobId(job.getJobId());
        response.setStatus(job.getStatus());
        response.setWikiPath(job.getWikiPath());
        response.setWorkspaceName(job.getWorkspaceName());
        response.setFolderPath(List.of());
        response.setOutputDirectory(job.getOutputDirectory());
        response.setTotalDocs(job.getTotalDocs());
        response.setExportedDocs(job.getExportedDocs());
        response.setFailedDocs(job.getFailedDocs());
        response.setPendingDocs(job.getPendingDocs());
        response.setRunningDocs(job.getRunningDocs());
        response.setStartedAt(job.getStartedAt());
        response.setFinishedAt(job.getFinishedAt());
        response.setMessage(job.getMessage());
        return response;
    }

    private void runJob(String jobId) {
        DingtalkExportJob job = jobMapper.findByJobId(jobId);
        LocalDateTime startedAt = LocalDateTime.now();
        try {
            job.setStatus(DingtalkExportJobStatus.RUNNING);
            job.setStartedAt(startedAt);
            job.setUpdatedAt(startedAt);
            jobMapper.updateStatusAndCounts(job);

            var parsed = pathParser.parse(job.getWikiPath());
            var folder = pathResolver.resolve(job.getOperatorId(), parsed);
            var collected = documentCollector.collect(job.getOperatorId(), folder, job.getIncludeSubfolders());
            LocalDateTime now = LocalDateTime.now();
            List<DingtalkExportDocument> documents = collected.stream().map(collectedDocument -> {
                DingtalkExportDocument document = new DingtalkExportDocument();
                document.setJobId(jobId);
                document.setDentryUuid(collectedDocument.dentryUuid());
                document.setDocName(collectedDocument.name());
                document.setSourcePathJson(toJsonArray(collectedDocument.sourcePath()));
                document.setStatus(DingtalkExportDocumentStatus.PENDING);
                document.setRetryCount(0);
                document.setMaxRetryCount(0);
                document.setCreatedAt(now);
                document.setUpdatedAt(now);
                return document;
            }).toList();
            if (!documents.isEmpty()) {
                documentMapper.batchInsert(documents);
            }
            job.setTotalDocs(documents.size());
            job.setPendingDocs(documents.size());
            job.setMessage("Documents collected");
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateStatusAndCounts(job);

            taskScheduler.process(job.getOperatorId(), jobId, Path.of(job.getOutputDirectory()));
            finishJob(job);
        } catch (Exception exception) {
            job.setStatus(DingtalkExportJobStatus.FAILED);
            job.setMessage(exception.getMessage());
            job.setFinishedAt(LocalDateTime.now());
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateStatusAndCounts(job);
        }
    }

    private void finishJob(DingtalkExportJob job) {
        List<DingtalkExportDocument> documents = documentMapper.findByJobId(job.getJobId());
        int success = (int) documents.stream().filter(document -> document.getStatus() == DingtalkExportDocumentStatus.SUCCESS).count();
        int failed = (int) documents.stream().filter(document -> document.getStatus() == DingtalkExportDocumentStatus.FAILED).count();
        job.setExportedDocs(success);
        job.setFailedDocs(failed);
        job.setPendingDocs(0);
        job.setRunningDocs(0);
        job.setStatus(failed == 0 ? DingtalkExportJobStatus.SUCCESS : success > 0 ? DingtalkExportJobStatus.PARTIAL_SUCCESS : DingtalkExportJobStatus.FAILED);
        job.setMessage("Export finished");
        job.setFinishedAt(LocalDateTime.now());
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.updateStatusAndCounts(job);
    }

    private String newJobId() {
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        return "exp_" + timestamp + "_" + suffix;
    }

    private String toJsonArray(List<String> values) {
        return "[" + values.stream()
                .map(value -> "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
                .reduce((left, right) -> left + "," + right)
                .orElse("") + "]";
    }
}
```

- [ ] **Step 6: Run controller test**

Run: `mvn -Dtest=DingtalkMarkdownExportControllerTests test`

Expected: PASS.

- [ ] **Step 7: Run broader verification**

Run: `mvn test`

Expected: PASS for unit tests. Mapper tests may require local MySQL; if unavailable, record the database prerequisite clearly.

- [ ] **Step 8: Commit**

```bash
git add src/main/java/com/example/dataplatform/service/DingtalkMarkdownExportService.java src/main/java/com/example/dataplatform/service/impl/DingtalkMarkdownExportServiceImpl.java src/main/java/com/example/dataplatform/controller/DingtalkMarkdownExportController.java src/test/java/com/example/dataplatform/controller/DingtalkMarkdownExportControllerTests.java
git commit -m "feat: add dingtalk markdown export api"
```

---

## Execution Notes

- Before executing tasks, inspect current `src/main/resources/application.yml`; it is already modified in the working tree and must not be overwritten blindly.
- Use fake `DingtalkClient` implementations for tests. Do not call real DingTalk during automated tests.
- Commit after each task so failures can be isolated and reviewed.
- After Task 8, manually test with a real DingTalk path only after `DINGTALK_APP_KEY`, `DINGTALK_APP_SECRET`, and a writable `outputDirectory` are configured.
## 2026-07-29 增量计划：执行器拆分与实时进度统计

**目标：** 在不改变现有 API 契约的前提下，拆分作业编排与文档导出执行器，并让作业进度在每个文档状态变化后实时刷新。

**完成记录：**

- [x] 明确执行器拆分方案：`dingtalkJobExecutor` 用于作业编排，`dingtalkDocumentExecutor` 用于单文档导出。
- [x] 明确配置边界：新增 `jobConcurrency` / `DINGTALK_JOB_CONCURRENCY`，保留 `exportConcurrency` / `DINGTALK_EXPORT_CONCURRENCY` 表示文档并发。
- [x] 明确实时进度方案：以 `dingtalk_export_document` 聚合状态计数，再回写 `dingtalk_export_job` 计数字段。

### Task A: 执行器拆分

**Files:**
- Modify: `src/main/java/com/example/dataplatform/config/DingtalkExportProperties.java`
- Modify: `src/main/java/com/example/dataplatform/config/DingtalkExportConfig.java`
- Modify: `src/main/resources/application.yml`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkMarkdownExportServiceImpl.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentTaskScheduler.java`
- Test: `src/test/java/com/example/dataplatform/config/DingtalkExportConfigTests.java`

**Interfaces:**
- Produces: `DingtalkExportProperties#getJobConcurrency()` with default `2`.
- Produces: bean `dingtalkJobExecutor`.
- Produces: bean `dingtalkDocumentExecutor`.
- Consumes: `DingtalkMarkdownExportServiceImpl` injects `@Qualifier("dingtalkJobExecutor") Executor`.
- Consumes: `DingtalkDocumentTaskScheduler` injects `@Qualifier("dingtalkDocumentExecutor") Executor`.

- [x] **Step 1: Write failing configuration test**

Create `src/test/java/com/example/dataplatform/config/DingtalkExportConfigTests.java` with an `ApplicationContextRunner` that registers `DingtalkExportConfig` and `DingtalkExportProperties`, sets `dingtalk.export.job-concurrency=2` and `dingtalk.export.export-concurrency=3`, and asserts both executor beans exist and are different instances.

- [x] **Step 2: Run red test**

Run: `E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=DingtalkExportConfigTests test`

Expected: FAIL because `jobConcurrency`, `dingtalkJobExecutor`, and `dingtalkDocumentExecutor` do not exist yet.

- [x] **Step 3: Implement minimal config split**

Add `jobConcurrency = 2`, create both executor beans, wire service to the job executor and scheduler to the document executor, and add `job-concurrency: ${DINGTALK_JOB_CONCURRENCY:2}` to `application.yml`.

- [x] **Step 4: Run green test**

Run: `E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=DingtalkExportConfigTests test`

Expected: PASS.

### Task B: 实时进度统计

**Files:**
- Create: `src/main/java/com/example/dataplatform/dingtalk/domain/internal/DingtalkDocumentStatusCount.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/mapper/DingtalkExportDocumentMapper.java`
- Modify: `src/main/resources/mapper/DingtalkExportDocumentMapper.xml`
- Create: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkExportProgressService.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentTaskScheduler.java`
- Test: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkExportProgressServiceTests.java`
- Test: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentTaskSchedulerTests.java`
- Test: `src/test/java/com/example/dataplatform/dingtalk/mapper/DingtalkExportMapperTests.java`

**Interfaces:**
- Produces: `DingtalkExportDocumentMapper#countByJobIdGroupByStatus(String jobId)`.
- Produces: `DingtalkExportProgressService#refreshCounts(String jobId)`.
- Consumes: `DingtalkDocumentTaskScheduler` calls `refreshCounts(jobId)` after updating a document to `RUNNING` and after updating it to `SUCCESS` or `FAILED`.

- [x] **Step 1: Write failing scheduler/progress tests**

Add tests proving the scheduler requests a refresh after each status transition, and proving the progress service maps `PENDING`, `RUNNING`, `SUCCESS`, and `FAILED` counts onto the job row.

- [x] **Step 2: Run red tests**

Run: `E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=DingtalkDocumentTaskSchedulerTests,DingtalkExportProgressServiceTests test`

Expected: FAIL because the progress service and mapper aggregation do not exist yet.

- [x] **Step 3: Implement minimal progress aggregation**

Add the status count model, mapper method and XML SQL, progress service, and scheduler refresh calls. The progress service must keep the current job status/message/timestamps and only update count fields plus `updatedAt`.

- [x] **Step 4: Run green tests and mapper coverage**

Run: `E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=DingtalkDocumentTaskSchedulerTests,DingtalkExportProgressServiceTests,DingtalkExportMapperTests test`

Expected: PASS.

### Task E: 本地已导出文件复用与原地更新

**Files:**
- Modify: `src/main/java/com/example/dataplatform/dingtalk/domain/internal/DingtalkDocumentExportPlan.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentIncrementalPlanner.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkMarkdownExportServiceImpl.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentExportWorker.java`
- Modify: `src/main/java/com/example/dataplatform/component/file/LocalExportWriter.java`
- Test: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentIncrementalPlannerTests.java`
- Test: `src/test/java/com/example/dataplatform/component/file/LocalExportWriterTests.java`
- Test: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentExportWorkerTests.java`

**Interfaces:**
- Produces: `DingtalkDocumentExportPlan` carries the reusable existing `localPath` from sync state.
- Preserves: unchanged documents are skipped only when remote metadata is unchanged and `local_path/README.md` exists.
- Preserves: missing local output forces a `PENDING` document task even when remote metadata is unchanged.
- Preserves: changed documents with existing sync state reuse the old `localPath` so output is overwritten in place.
- Produces: `LocalExportWriter#prepareDocumentDirectory(Path)` cleans generated files before a fresh write.

- [x] **Step 1: Record local reuse semantics in spec and plan**

Clarify skip, repair and overwrite rules before implementation.

- [x] **Step 2: Write failing tests**

Add planner tests for existing local README vs missing local README, writer tests for generated-directory cleanup, and worker tests proving an existing `localPath` is reused instead of creating a new job directory.

- [x] **Step 3: Run red tests**

Run:

```bash
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DingtalkDocumentIncrementalPlannerTests,LocalExportWriterTests,DingtalkDocumentExportWorkerTests" test
```

Expected: FAIL before implementation because planner does not check local files, plan does not carry `localPath`, writer has no cleanup hook, and worker ignores existing `localPath`.

- [x] **Step 4: Implement local reuse and clean overwrite**

Extend export plans with existing local path, pass it into inserted document rows, use existing `localPath` in the worker when present, and clean generated outputs before exporting into that directory.

- [x] **Step 5: Verify**

Run targeted tests and then full test suite with `E:\Maven\apache-maven-3.8.6\bin\mvn.cmd test`.

### Task F: 稳定输出根目录，不再按 jobId 新建目录

**Files:**
- Modify: `src/main/java/com/example/dataplatform/common/util/SafePathUtil.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkMarkdownExportServiceImpl.java`
- Modify: `src/test/java/com/example/dataplatform/common/util/SafePathUtilTests.java`
- Modify: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkMarkdownExportServiceImplTests.java`

**Interfaces:**
- Preserves: `jobId` is still generated, persisted and returned by API for progress tracking.
- Changes: `SafePathUtil.resolveOutputRoot(requestedOutputDirectory, jobId)` validates and returns `requestedOutputDirectory` itself.
- Changes: job `outputDirectory` and scheduler `jobOutputRoot` use the stable caller-provided root, not `outputDirectory/jobId`.
- Preserves: updated documents with existing sync state reuse and overwrite the previous `localPath`.

- [x] **Step 1: Record stable output root semantics in spec and plan**

Replace the old “unique job subdirectory” rule with stable output root behavior.

- [x] **Step 2: Write failing tests**

Update path and service tests to expect `E:/exports/dingtalk` rather than `E:/exports/dingtalk/exp_001`.

- [x] **Step 3: Run red tests**

Run:

```bash
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=SafePathUtilTests,DingtalkMarkdownExportServiceImplTests" test
```

Expected: FAIL before implementation because `resolveOutputRoot` still appends `jobId`.

- [x] **Step 4: Implement stable output root**

Change `resolveOutputRoot` to return the normalized requested output directory after validation. Keep the method signature to minimize call-site churn.

- [x] **Step 5: Verify**

Run targeted tests, then full `E:\Maven\apache-maven-3.8.6\bin\mvn.cmd test` and `git diff --check`.

### Task G: 导出链路超时、重试和快速失败

**Files:**
- Modify: `src/main/java/com/example/dataplatform/config/DingtalkExportProperties.java`
- Modify: `src/main/resources/application.yml`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/client/DingtalkHttpClient.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentExportWorker.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentTaskScheduler.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/mapper/DingtalkExportDocumentMapper.java`
- Modify: `src/main/resources/mapper/DingtalkExportDocumentMapper.xml`
- Test: `src/test/java/com/example/dataplatform/dingtalk/client/DingtalkHttpClientTests.java`
- Test: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentExportWorkerTests.java`
- Test: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentTaskSchedulerTests.java`

**Interfaces:**
- Produces: `DingtalkExportProperties#getHttpConnectTimeoutSeconds()`, `getHttpReadTimeoutSeconds()`, `getDocumentTimeoutSeconds()`, `getJobTimeoutSeconds()`, `getRetryInitialDelaySeconds()`, and `getRetryMaxDelaySeconds()`.
- Produces: `DingtalkHttpClient` uses configured connect/read timeout for OpenAPI and download requests.
- Produces: `DingtalkDocumentExportWorker.exportDocument(...)` retries retryable failures up to `exportMaxRetryCount`, fast-fails unsupported extensions, and records retry counts.
- Produces: `DingtalkDocumentTaskScheduler.process(...)` converts per-document timeout or async execution errors into failed document rows and refreshes progress.
- Produces: `DingtalkExportDocumentMapper#findActiveDocumentsStartedBefore(String jobId, LocalDateTime deadline)` for stale active document cleanup.

- [x] **Step 1: Record reliability policy in spec**

Update the original spec to require HTTP timeouts, DingTalk export polling timeout, single-document timeout, Job timeout, finite retries, retryable error classification, unsupported-extension fast failure, and immediate `taskId` persistence where possible.

- [x] **Step 2: Record implementation work in plan**

Append this task to the original plan so the reliability behavior is tracked with the rest of the DingTalk export architecture.

- [x] **Step 3: Add HTTP timeout regression test**

Create `DingtalkHttpClientTests#downloadFileFailsWhenRemoteServerStopsSendingData`, using a local HTTP server that accepts a request but delays the body. Configure `httpReadTimeoutSeconds=1`; assert `downloadFile(...)` raises `BusinessException` with `DINGTALK_DOWNLOAD_FAILED` within 3 seconds.

- [x] **Step 4: Implement HTTP timeout configuration**

Add `httpConnectTimeoutSeconds=10` and `httpReadTimeoutSeconds=120` to `DingtalkExportProperties` and `application.yml`. Build `DingtalkHttpClient` with a `JdkClientHttpRequestFactory` using these timeouts, and use the configured client for downloads instead of `RestClient.create()`.

- [x] **Step 5: Add fast-failure regression test**

Add a worker test where `docName` ends in `.able`. Assert no DingTalk export format is submitted, the document fails immediately, `errorCode=DINGTALK_EXPORT_FAILED`, `retryCount=0`, and the error message names the unsupported extension.

- [x] **Step 6: Implement unsupported-extension fast failure**

Add an unsupported top-level extension set containing `.able`, `.amind`, and `.dlink`. In `exportDocumentContent(...)`, before Markdown export, throw a non-retryable `BusinessException` for these extensions.

- [x] **Step 7: Add retry regression tests**

Add worker tests proving a retryable download failure is retried up to `exportMaxRetryCount`, then succeeds, and an unsupported-extension failure is not retried.

- [x] **Step 8: Implement retry policy**

Extend worker construction to accept retry configuration from properties. Wrap a single attempt in retry orchestration. Retry only retryable `BusinessException` codes and transient HTTP messages. Increment `retryCount` after failed attempts, preserve `maxRetryCount`, and set final error details after retries are exhausted.

- [x] **Step 9: Add scheduler document-timeout regression test**

Add a scheduler test using an executor and worker that never completes within `documentTimeoutSeconds=1`. Assert the scheduler marks the document `FAILED`, sets `errorCode=DINGTALK_EXPORT_TIMEOUT`, sets `finishedAt`, calls `updateProgress`, and refreshes counts.

- [x] **Step 10: Implement scheduler timeout handling**

Inject `DingtalkExportProperties` into `DingtalkDocumentTaskScheduler`. Wrap document futures with `orTimeout(documentTimeoutSeconds, SECONDS)` and convert timeout/completion exceptions into failed document rows. Avoid throwing from `process(...)` for a single document failure.

- [x] **Step 11: Add job stale-running cleanup test**

Add a mapper/service-level test proving stale `RUNNING`/`PENDING` rows older than job timeout are marked `FAILED` before job finalization.

- [x] **Step 12: Implement job timeout cleanup**

Add mapper methods to find stale active documents by `jobId` and `startedAt/updatedAt` threshold, mark them failed, and refresh counts before final job status calculation.

- [x] **Step 13: Verify**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DingtalkHttpClientTests,DingtalkDocumentExportWorkerTests,DingtalkDocumentTaskSchedulerTests,DingtalkMarkdownExportServiceImplTests" test
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd test
git diff --check
```

Expected: all tests pass; smoke test may remain skipped; `git diff --check` has no whitespace errors apart from existing CRLF warnings.

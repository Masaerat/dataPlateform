# 文档交付模块 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 新增文档交付模块，让外部调用方输入一个钉钉 Wiki 目录路径后，可以异步生成并下载该目录下文档的 zip 交付包。

**Architecture:** 新增 `com.example.dataplatform.documentdelivery` 模块，Controller 只负责 HTTP 边界，Service 负责任务编排，PathResolveService 复用现有钉钉路径解析能力，PackageService 负责 zip 生成。第一版复用现有 `DingtalkMarkdownExportService` 做导出，不复制钉钉下载逻辑。

**Tech Stack:** Spring Boot、Spring MVC、Jakarta Validation、MyBatis、Flyway、JUnit 5、Mockito、AssertJ、Java NIO、`java.util.zip`。

## Global Constraints

- 文档内容必须使用中文。
- 第一版只支持 `DINGTALK_WIKI` 来源，但接口和模块命名保持通用。
- 对外创建接口为 `POST /api/document-deliveries`。
- 对外查询接口为 `GET /api/document-deliveries/{deliveryId}`。
- 对外下载接口为 `GET /api/document-deliveries/{deliveryId}/download`。
- 交付任务必须异步执行，不在创建接口里同步生成 zip。
- 现有 `/api/dingtalk/markdown-exports` 行为保持不变。
- 第一版不实现 Wiki 分类、RAG、全文搜索、前端、权限、租户隔离和定时清理。
- 第一版 `FORCE_REFRESH` 可以先返回 `DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED`，不强行改造现有导出模块。
- 每个任务完成后运行对应测试，并做一次小提交。

---

## 文件结构

新增文件：

- `src/main/resources/db/migration/V3__create_document_delivery_job.sql`：创建 `document_delivery_job` 表。
- `src/main/java/com/example/dataplatform/documentdelivery/domain/enums/DocumentDeliveryStatus.java`：交付任务状态。
- `src/main/java/com/example/dataplatform/documentdelivery/domain/enums/DocumentSourceType.java`：文档来源类型。
- `src/main/java/com/example/dataplatform/documentdelivery/domain/enums/DocumentRefreshPolicy.java`：刷新策略。
- `src/main/java/com/example/dataplatform/documentdelivery/domain/entity/DocumentDeliveryJob.java`：交付任务实体。
- `src/main/java/com/example/dataplatform/documentdelivery/domain/dto/DocumentDeliveryCreateRequest.java`：创建请求 DTO。
- `src/main/java/com/example/dataplatform/documentdelivery/domain/vo/DocumentDeliveryCreateResponse.java`：创建响应 VO。
- `src/main/java/com/example/dataplatform/documentdelivery/domain/vo/DocumentDeliveryJobResponse.java`：查询响应 VO。
- `src/main/java/com/example/dataplatform/documentdelivery/domain/internal/ResolvedDocumentSource.java`：路径解析结果。
- `src/main/java/com/example/dataplatform/documentdelivery/domain/internal/DocumentPackageResult.java`：打包结果。
- `src/main/java/com/example/dataplatform/documentdelivery/domain/internal/DocumentDeliveryDownload.java`：下载结果。
- `src/main/java/com/example/dataplatform/documentdelivery/mapper/DocumentDeliveryJobMapper.java`：交付任务 Mapper。
- `src/main/resources/mapper/DocumentDeliveryJobMapper.xml`：交付任务 SQL。
- `src/main/java/com/example/dataplatform/documentdelivery/service/DocumentDeliveryService.java`：交付服务接口。
- `src/main/java/com/example/dataplatform/documentdelivery/service/DocumentPathResolveService.java`：路径解析接口。
- `src/main/java/com/example/dataplatform/documentdelivery/service/DocumentPackageService.java`：打包接口。
- `src/main/java/com/example/dataplatform/documentdelivery/service/impl/DingtalkWikiDocumentPathResolveService.java`：钉钉 Wiki 路径解析实现。
- `src/main/java/com/example/dataplatform/documentdelivery/service/impl/ZipDocumentPackageService.java`：zip 打包实现。
- `src/main/java/com/example/dataplatform/documentdelivery/service/impl/DocumentDeliveryServiceImpl.java`：交付编排实现。
- `src/main/java/com/example/dataplatform/documentdelivery/controller/DocumentDeliveryController.java`：REST Controller。
- `src/test/java/com/example/dataplatform/documentdelivery/mapper/DocumentDeliveryJobMapperTests.java`：交付任务 Mapper 测试。
- `src/test/java/com/example/dataplatform/documentdelivery/domain/dto/DocumentDeliveryCreateRequestValidationTests.java`：请求校验测试。
- `src/test/java/com/example/dataplatform/documentdelivery/service/impl/DingtalkWikiDocumentPathResolveServiceTests.java`：路径解析服务测试。
- `src/test/java/com/example/dataplatform/documentdelivery/service/impl/ZipDocumentPackageServiceTests.java`：打包服务测试。
- `src/test/java/com/example/dataplatform/documentdelivery/service/impl/DocumentDeliveryServiceImplTests.java`：交付编排测试。
- `src/test/java/com/example/dataplatform/documentdelivery/controller/DocumentDeliveryControllerTests.java`：Controller 测试。

修改文件：

- `src/main/java/com/example/dataplatform/common/exception/ErrorCode.java`：新增文档交付错误码。
- `src/main/java/com/example/dataplatform/config/DingtalkExportConfig.java`：复用或新增交付任务执行线程池。
- `src/main/java/com/example/dataplatform/dingtalk/mapper/DingtalkExportDocumentMapper.java`：新增按多个状态查询文档的方法。
- `src/main/resources/mapper/DingtalkExportDocumentMapper.xml`：新增对应 SQL。
- `src/test/java/com/example/dataplatform/dingtalk/mapper/DingtalkExportMapperTests.java`：覆盖新增文档查询方法。

---

### Task 1: 数据库表、枚举和 Mapper

**Files:**
- Create: `src/main/resources/db/migration/V3__create_document_delivery_job.sql`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/domain/enums/DocumentDeliveryStatus.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/domain/enums/DocumentSourceType.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/domain/enums/DocumentRefreshPolicy.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/domain/entity/DocumentDeliveryJob.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/mapper/DocumentDeliveryJobMapper.java`
- Create: `src/main/resources/mapper/DocumentDeliveryJobMapper.xml`
- Test: `src/test/java/com/example/dataplatform/documentdelivery/mapper/DocumentDeliveryJobMapperTests.java`

**Interfaces:**
- Produces: `DocumentDeliveryJobMapper.insert(DocumentDeliveryJob job): int`
- Produces: `DocumentDeliveryJobMapper.findByDeliveryId(String deliveryId): DocumentDeliveryJob`
- Produces: `DocumentDeliveryJobMapper.update(DocumentDeliveryJob job): int`
- Produces: `DocumentDeliveryStatus` values `PENDING, RESOLVING, EXPORTING, PACKAGING, SUCCESS, FAILED, EXPIRED`
- Produces: `DocumentSourceType.DINGTALK_WIKI`
- Produces: `DocumentRefreshPolicy` values `USE_CACHE, REFRESH_IF_STALE, FORCE_REFRESH`

- [ ] **Step 1: 写失败的 Mapper 测试**

在 `DocumentDeliveryJobMapperTests` 中写入：

```java
@MybatisTest
class DocumentDeliveryJobMapperTests {
    @Autowired
    private DocumentDeliveryJobMapper mapper;

    @Test
    void insertsFindsAndUpdatesDeliveryJob() {
        LocalDateTime now = LocalDateTime.now();
        DocumentDeliveryJob job = new DocumentDeliveryJob();
        job.setDeliveryId("del_mapper_001");
        job.setSourceType(DocumentSourceType.DINGTALK_WIKI);
        job.setSourcePath("知识库/目录A");
        job.setIncludeSubfolders(true);
        job.setRefreshPolicy(DocumentRefreshPolicy.REFRESH_IF_STALE);
        job.setStatus(DocumentDeliveryStatus.PENDING);
        job.setTotalDocs(0);
        job.setExportedDocs(0);
        job.setFailedDocs(0);
        job.setMessage("文档交付任务已创建。");
        job.setCreatedAt(now);
        job.setUpdatedAt(now);

        assertThat(mapper.insert(job)).isEqualTo(1);

        DocumentDeliveryJob found = mapper.findByDeliveryId("del_mapper_001");
        assertThat(found.getSourcePath()).isEqualTo("知识库/目录A");
        assertThat(found.getStatus()).isEqualTo(DocumentDeliveryStatus.PENDING);

        found.setStatus(DocumentDeliveryStatus.SUCCESS);
        found.setExportJobId("exp_mapper_001");
        found.setPackagePath("E:/exports/dingtalk/.packages/del_mapper_001.zip");
        found.setPackageSizeBytes(128L);
        found.setTotalDocs(2);
        found.setExportedDocs(2);
        found.setFailedDocs(0);
        found.setFinishedAt(now.plusSeconds(1));
        found.setUpdatedAt(now.plusSeconds(1));

        assertThat(mapper.update(found)).isEqualTo(1);
        DocumentDeliveryJob updated = mapper.findByDeliveryId("del_mapper_001");
        assertThat(updated.getStatus()).isEqualTo(DocumentDeliveryStatus.SUCCESS);
        assertThat(updated.getExportJobId()).isEqualTo("exp_mapper_001");
        assertThat(updated.getPackageSizeBytes()).isEqualTo(128L);
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DocumentDeliveryJobMapperTests" test
```

Expected: 编译失败或 Mapper Bean 不存在。

- [ ] **Step 3: 创建迁移、枚举、实体和 Mapper**

`V3__create_document_delivery_job.sql` 使用 Spec 中的建表 SQL。

`DocumentDeliveryStatus.java`：

```java
package com.example.dataplatform.documentdelivery.domain.enums;

public enum DocumentDeliveryStatus {
    PENDING,
    RESOLVING,
    EXPORTING,
    PACKAGING,
    SUCCESS,
    FAILED,
    EXPIRED
}
```

`DocumentSourceType.java`：

```java
package com.example.dataplatform.documentdelivery.domain.enums;

public enum DocumentSourceType {
    DINGTALK_WIKI
}
```

`DocumentRefreshPolicy.java`：

```java
package com.example.dataplatform.documentdelivery.domain.enums;

public enum DocumentRefreshPolicy {
    USE_CACHE,
    REFRESH_IF_STALE,
    FORCE_REFRESH
}
```

`DocumentDeliveryJob.java` 使用 Lombok `@Data`，字段和表字段保持一致，时间字段使用 `LocalDateTime`。

`DocumentDeliveryJobMapper.java`：

```java
@Mapper
public interface DocumentDeliveryJobMapper {
    int insert(DocumentDeliveryJob job);

    DocumentDeliveryJob findByDeliveryId(String deliveryId);

    int update(DocumentDeliveryJob job);
}
```

- [ ] **Step 4: 编写 MyBatis XML**

`DocumentDeliveryJobMapper.xml` 中定义 `DeliveryJobResultMap`，枚举字段使用对应 Java enum 类型。`update` 更新除 `id`、`delivery_id`、`created_at` 外的业务字段。

- [ ] **Step 5: 运行测试确认通过**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DocumentDeliveryJobMapperTests" test
```

Expected: PASS。

- [ ] **Step 6: 提交**

```powershell
git add src/main/resources/db/migration/V3__create_document_delivery_job.sql src/main/java/com/example/dataplatform/documentdelivery src/main/resources/mapper/DocumentDeliveryJobMapper.xml src/test/java/com/example/dataplatform/documentdelivery/mapper/DocumentDeliveryJobMapperTests.java
git commit -m "feat: add document delivery job persistence"
```

---

### Task 2: 请求响应模型、错误码和 Controller 骨架

**Files:**
- Create: `src/main/java/com/example/dataplatform/documentdelivery/domain/dto/DocumentDeliveryCreateRequest.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/domain/vo/DocumentDeliveryCreateResponse.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/domain/vo/DocumentDeliveryJobResponse.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/domain/internal/DocumentDeliveryDownload.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/service/DocumentDeliveryService.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/controller/DocumentDeliveryController.java`
- Modify: `src/main/java/com/example/dataplatform/common/exception/ErrorCode.java`
- Test: `src/test/java/com/example/dataplatform/documentdelivery/domain/dto/DocumentDeliveryCreateRequestValidationTests.java`
- Test: `src/test/java/com/example/dataplatform/documentdelivery/controller/DocumentDeliveryControllerTests.java`

**Interfaces:**
- Consumes: `DocumentDeliveryStatus`, `DocumentSourceType`, `DocumentRefreshPolicy`
- Produces: `DocumentDeliveryService.create(DocumentDeliveryCreateRequest request): DocumentDeliveryCreateResponse`
- Produces: `DocumentDeliveryService.get(String deliveryId): DocumentDeliveryJobResponse`
- Produces: `DocumentDeliveryService.download(String deliveryId): DocumentDeliveryDownload`
- Produces: `DocumentDeliveryDownload(Path path, String filename, long sizeBytes)`

- [ ] **Step 1: 写失败的请求校验测试**

`DocumentDeliveryCreateRequestValidationTests` 使用 `jakarta.validation.Validator`，覆盖：

```java
@Test
void rejectsBlankPath() {
    DocumentDeliveryCreateRequest request = new DocumentDeliveryCreateRequest();
    request.setPath(" ");
    assertThat(validator.validate(request))
            .extracting(violation -> violation.getPropertyPath().toString())
            .contains("path");
}
```

再覆盖默认值：

```java
@Test
void appliesDefaults() {
    DocumentDeliveryCreateRequest request = new DocumentDeliveryCreateRequest();
    request.setPath("知识库/目录A");
    assertThat(request.getIncludeSubfolders()).isTrue();
    assertThat(request.getRefreshPolicy()).isEqualTo(DocumentRefreshPolicy.REFRESH_IF_STALE);
}
```

- [ ] **Step 2: 写失败的 Controller 测试**

`DocumentDeliveryControllerTests` 使用 `@WebMvcTest(DocumentDeliveryController.class)` 和 `@MockitoBean DocumentDeliveryService`。覆盖创建、查询、未完成下载：

```java
@Test
void createsDeliveryJob() throws Exception {
    when(deliveryService.create(any()))
            .thenReturn(new DocumentDeliveryCreateResponse(
                    "del_001",
                    DocumentDeliveryStatus.PENDING,
                    "知识库/目录A",
                    DocumentSourceType.DINGTALK_WIKI,
                    null,
                    "文档交付任务已创建。"
            ));

    mockMvc.perform(post("/api/document-deliveries")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {
                              "path": "知识库/目录A",
                              "includeSubfolders": true,
                              "refreshPolicy": "REFRESH_IF_STALE"
                            }
                            """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.deliveryId").value("del_001"))
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.sourceType").value("DINGTALK_WIKI"));
}
```

- [ ] **Step 3: 运行测试确认失败**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DocumentDeliveryCreateRequestValidationTests,DocumentDeliveryControllerTests" test
```

Expected: 编译失败，DTO、VO、Controller、Service 不存在。

- [ ] **Step 4: 实现 DTO、VO、Service 接口和 Controller**

`DocumentDeliveryCreateRequest`：

```java
@Data
public class DocumentDeliveryCreateRequest {
    @NotBlank
    private String path;

    private Boolean includeSubfolders = true;

    private DocumentRefreshPolicy refreshPolicy = DocumentRefreshPolicy.REFRESH_IF_STALE;
}
```

`DocumentDeliveryController.download` 返回：

```java
@GetMapping("/{deliveryId}/download")
public ResponseEntity<Resource> download(@PathVariable String deliveryId) {
    DocumentDeliveryDownload download = deliveryService.download(deliveryId);
    Resource resource = new FileSystemResource(download.path());
    return ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + download.filename() + "\"")
            .contentLength(download.sizeBytes())
            .body(resource);
}
```

后续 Task 会把 `contentType` 调整为 `application/zip` 并补齐业务实现。

- [ ] **Step 5: 新增错误码**

在 `ErrorCode` 中追加：

```java
DOCUMENT_DELIVERY_PATH_NOT_FOUND,
DOCUMENT_DELIVERY_CACHE_MISSING,
DOCUMENT_DELIVERY_EXPORT_FAILED,
DOCUMENT_DELIVERY_PACKAGE_FAILED,
DOCUMENT_DELIVERY_NOT_READY,
DOCUMENT_DELIVERY_PACKAGE_NOT_FOUND,
DOCUMENT_DELIVERY_EXPIRED,
DOCUMENT_DELIVERY_INVALID_STATUS,
DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED
```

- [ ] **Step 6: 运行测试确认通过**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DocumentDeliveryCreateRequestValidationTests,DocumentDeliveryControllerTests" test
```

Expected: PASS。

- [ ] **Step 7: 提交**

```powershell
git add src/main/java/com/example/dataplatform/documentdelivery src/main/java/com/example/dataplatform/common/exception/ErrorCode.java src/test/java/com/example/dataplatform/documentdelivery
git commit -m "feat: add document delivery api boundary"
```

---

### Task 3: 路径解析服务

**Files:**
- Create: `src/main/java/com/example/dataplatform/documentdelivery/domain/internal/ResolvedDocumentSource.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/service/DocumentPathResolveService.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/service/impl/DingtalkWikiDocumentPathResolveService.java`
- Test: `src/test/java/com/example/dataplatform/documentdelivery/service/impl/DingtalkWikiDocumentPathResolveServiceTests.java`

**Interfaces:**
- Produces: `DocumentPathResolveService.resolve(String path): ResolvedDocumentSource`
- Produces: `ResolvedDocumentSource(DocumentSourceType sourceType, String sourcePath, String workspaceName, List<String> folderPath)`
- Consumes: `WikiPathParser.parse(String wikiPath)`
- Consumes: `DingtalkWikiPathResolver.resolve(String operatorId, ParsedWikiPath parsed)`

- [ ] **Step 1: 写失败测试**

使用 Mockito mock `WikiPathParser`、`DingtalkWikiPathResolver`、`DingtalkExportProperties`。覆盖有效路径：

```java
@Test
void resolvesDingtalkWikiPath() {
    when(properties.getOperatorId()).thenReturn("operator-1");
    ParsedWikiPath parsed = new ParsedWikiPath("知识库", List.of("目录A"));
    when(pathParser.parse("知识库/目录A")).thenReturn(parsed);
    when(pathResolver.resolve(eq("operator-1"), eq(parsed)))
            .thenReturn(new ResolvedWikiFolder("workspace-1", "node-1"));

    ResolvedDocumentSource source = service.resolve("知识库/目录A");

    assertThat(source.sourceType()).isEqualTo(DocumentSourceType.DINGTALK_WIKI);
    assertThat(source.sourcePath()).isEqualTo("知识库/目录A");
    assertThat(source.workspaceName()).isEqualTo("知识库");
    assertThat(source.folderPath()).containsExactly("目录A");
}
```

覆盖 `operatorId` 为空：

```java
@Test
void rejectsMissingOperatorId() {
    when(properties.getOperatorId()).thenReturn(" ");
    assertThatThrownBy(() -> service.resolve("知识库/目录A"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("dingtalk.export.operator-id");
}
```

- [ ] **Step 2: 运行测试确认失败**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DingtalkWikiDocumentPathResolveServiceTests" test
```

Expected: 编译失败或类不存在。

- [ ] **Step 3: 实现路径解析服务**

`DocumentPathResolveService`：

```java
public interface DocumentPathResolveService {
    ResolvedDocumentSource resolve(String path);
}
```

`ResolvedDocumentSource`：

```java
public record ResolvedDocumentSource(
        DocumentSourceType sourceType,
        String sourcePath,
        String workspaceName,
        List<String> folderPath
) {
}
```

`DingtalkWikiDocumentPathResolveService` 使用 `@Service`，读取 `properties.getOperatorId()`，调用 `pathParser.parse(path)` 和 `pathResolver.resolve(operatorId, parsed)`。解析器调用成功即表示路径存在；返回值暂不向后续暴露钉钉节点细节，后面如需要再扩展 record 字段。

- [ ] **Step 4: 运行测试确认通过**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DingtalkWikiDocumentPathResolveServiceTests" test
```

Expected: PASS。

- [ ] **Step 5: 提交**

```powershell
git add src/main/java/com/example/dataplatform/documentdelivery src/test/java/com/example/dataplatform/documentdelivery/service/impl/DingtalkWikiDocumentPathResolveServiceTests.java
git commit -m "feat: resolve document delivery source paths"
```

---

### Task 4: 导出文档明细查询能力

**Files:**
- Modify: `src/main/java/com/example/dataplatform/dingtalk/mapper/DingtalkExportDocumentMapper.java`
- Modify: `src/main/resources/mapper/DingtalkExportDocumentMapper.xml`
- Test: `src/test/java/com/example/dataplatform/dingtalk/mapper/DingtalkExportMapperTests.java`

**Interfaces:**
- Produces: `DingtalkExportDocumentMapper.findByJobIdAndStatuses(String jobId, List<DingtalkExportDocumentStatus> statuses): List<DingtalkExportDocument>`
- Consumes: `DingtalkExportDocumentStatus.SUCCESS`
- Consumes: `DingtalkExportDocumentStatus.SKIPPED`
- Consumes: `DingtalkExportDocumentStatus.FAILED`

- [ ] **Step 1: 写失败测试**

在 `DingtalkExportMapperTests` 增加：

```java
@Test
void findsDocumentsByMultipleStatuses() {
    LocalDateTime now = LocalDateTime.now();
    DingtalkExportJob job = newJob("exp_mapper_multi_status", now);
    assertThat(jobMapper.insert(job)).isEqualTo(1);

    assertThat(documentMapper.batchInsert(List.of(
            newDocument("exp_mapper_multi_status", "doc-success", DingtalkExportDocumentStatus.SUCCESS, now),
            newDocument("exp_mapper_multi_status", "doc-skipped", DingtalkExportDocumentStatus.SKIPPED, now),
            newDocument("exp_mapper_multi_status", "doc-failed", DingtalkExportDocumentStatus.FAILED, now)
    ))).isEqualTo(3);

    assertThat(documentMapper.findByJobIdAndStatuses(
            "exp_mapper_multi_status",
            List.of(DingtalkExportDocumentStatus.SUCCESS, DingtalkExportDocumentStatus.SKIPPED)
    )).extracting(DingtalkExportDocument::getDentryUuid)
            .containsExactly("doc-success", "doc-skipped");
}
```

- [ ] **Step 2: 运行测试确认失败**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DingtalkExportMapperTests#findsDocumentsByMultipleStatuses" test
```

Expected: 编译失败，Mapper 方法不存在。

- [ ] **Step 3: 实现 Mapper 方法**

Java 接口：

```java
List<DingtalkExportDocument> findByJobIdAndStatuses(@Param("jobId") String jobId,
                                                    @Param("statuses") List<DingtalkExportDocumentStatus> statuses);
```

XML：

```xml
<select id="findByJobIdAndStatuses" resultMap="DocumentResultMap">
    SELECT *
    FROM dingtalk_export_document
    WHERE job_id = #{jobId}
      AND status IN
      <foreach collection="statuses" item="status" open="(" separator="," close=")">
          #{status}
      </foreach>
    ORDER BY id
</select>
```

- [ ] **Step 4: 运行测试确认通过**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DingtalkExportMapperTests#findsDocumentsByMultipleStatuses" test
```

Expected: PASS。

- [ ] **Step 5: 提交**

```powershell
git add src/main/java/com/example/dataplatform/dingtalk/mapper/DingtalkExportDocumentMapper.java src/main/resources/mapper/DingtalkExportDocumentMapper.xml src/test/java/com/example/dataplatform/dingtalk/mapper/DingtalkExportMapperTests.java
git commit -m "feat: query export documents by statuses"
```

---

### Task 5: Zip 打包服务

**Files:**
- Create: `src/main/java/com/example/dataplatform/documentdelivery/domain/internal/DocumentPackageResult.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/service/DocumentPackageService.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/service/impl/ZipDocumentPackageService.java`
- Test: `src/test/java/com/example/dataplatform/documentdelivery/service/impl/ZipDocumentPackageServiceTests.java`

**Interfaces:**
- Produces: `DocumentPackageService.packageExport(String deliveryId, String outputDirectory, List<DingtalkExportDocument> packageableDocuments, List<DingtalkExportDocument> failedDocuments): DocumentPackageResult`
- Produces: `DocumentPackageResult(Path packagePath, long packageSizeBytes, int packagedDocs, int failedDocs)`

- [ ] **Step 1: 写失败测试**

测试创建临时目录，模拟两个成功文档目录和一个失败文档：

```java
@TempDir
Path tempDir;

@Test
void packagesSuccessfulDocumentsAndFailureReport() throws IOException {
    Path docA = Files.createDirectories(tempDir.resolve("目录A/文档A"));
    Files.writeString(docA.resolve("README.md"), "# 文档A");
    Path docB = Files.createDirectories(tempDir.resolve("目录A/文档B"));
    Files.writeString(docB.resolve("README.md"), "# 文档B");

    DingtalkExportDocument successA = document("文档A", "[\"目录A\",\"文档A\"]", docA.toString(), null, null);
    DingtalkExportDocument successB = document("文档B", "[\"目录A\",\"文档B\"]", docB.toString(), null, null);
    DingtalkExportDocument failed = document("文档C", "[\"目录A\",\"文档C\"]", null,
            "DINGTALK_EXPORT_TIMEOUT", "导出超时。");

    DocumentPackageResult result = service.packageExport(
            "del_zip_001",
            tempDir.toString(),
            List.of(successA, successB),
            List.of(failed)
    );

    assertThat(result.packagedDocs()).isEqualTo(2);
    assertThat(result.failedDocs()).isEqualTo(1);
    assertThat(result.packagePath()).exists();

    try (ZipFile zipFile = new ZipFile(result.packagePath().toFile())) {
        assertThat(zipFile.getEntry("目录A/文档A/README.md")).isNotNull();
        assertThat(zipFile.getEntry("目录A/文档B/README.md")).isNotNull();
        assertThat(zipFile.getEntry("_failed-documents.json")).isNotNull();
    }
}
```

再覆盖全部本地路径不存在：

```java
@Test
void rejectsWhenNoPackageableLocalPathExists() {
    DingtalkExportDocument missing = document("文档A", "[\"目录A\",\"文档A\"]",
            tempDir.resolve("missing").toString(), null, null);

    assertThatThrownBy(() -> service.packageExport("del_zip_missing", tempDir.toString(), List.of(missing), List.of()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("No packageable documents");
}
```

- [ ] **Step 2: 运行测试确认失败**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=ZipDocumentPackageServiceTests" test
```

Expected: 编译失败，打包服务不存在。

- [ ] **Step 3: 实现打包服务**

实现规则：

- 创建 `<outputDirectory>/.packages`。
- zip 路径为 `<outputDirectory>/.packages/<deliveryId>.zip`。
- 对每个 `localPath` 存在的文档：
  - 如果 `localPath` 是目录，递归加入目录下所有普通文件。
  - 如果 `localPath` 是文件，加入该文件。
  - zip entry 使用相对 `outputDirectory` 的路径，并将 `\` 替换为 `/`。
- 对失败文档写入 `_failed-documents.json`。
- 如果没有任何文件被加入 zip，抛出 `BusinessException(ErrorCode.DOCUMENT_DELIVERY_PACKAGE_FAILED, "No packageable documents found")`。

核心代码形态：

```java
try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(packagePath))) {
    for (DingtalkExportDocument document : packageableDocuments) {
        Path localPath = Path.of(document.getLocalPath());
        if (!Files.exists(localPath)) {
            continue;
        }
        addPath(zip, outputRoot, localPath);
    }
    if (!failedDocuments.isEmpty()) {
        addFailureReport(zip, failedDocuments);
    }
}
```

- [ ] **Step 4: 运行测试确认通过**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=ZipDocumentPackageServiceTests" test
```

Expected: PASS。

- [ ] **Step 5: 提交**

```powershell
git add src/main/java/com/example/dataplatform/documentdelivery src/test/java/com/example/dataplatform/documentdelivery/service/impl/ZipDocumentPackageServiceTests.java
git commit -m "feat: package document delivery exports"
```

---

### Task 6: 交付编排服务

**Files:**
- Create: `src/main/java/com/example/dataplatform/documentdelivery/service/impl/DocumentDeliveryServiceImpl.java`
- Modify: `src/main/java/com/example/dataplatform/config/DingtalkExportConfig.java`
- Test: `src/test/java/com/example/dataplatform/documentdelivery/service/impl/DocumentDeliveryServiceImplTests.java`

**Interfaces:**
- Consumes: `DocumentDeliveryJobMapper`
- Consumes: `DocumentPathResolveService.resolve(String path)`
- Consumes: `DingtalkMarkdownExportService.create(DingtalkMarkdownExportCreateRequest request)`
- Consumes: `DingtalkMarkdownExportService.get(String jobId)`
- Consumes: `DingtalkExportDocumentMapper.findByJobIdAndStatuses(String jobId, List<DingtalkExportDocumentStatus> statuses)`
- Consumes: `DocumentPackageService.packageExport(...)`
- Produces: `DocumentDeliveryServiceImpl.create(...)`
- Produces: `DocumentDeliveryServiceImpl.get(...)`
- Produces: `DocumentDeliveryServiceImpl.download(...)`

- [ ] **Step 1: 写失败测试：创建任务并异步执行成功**

用直接执行的 Executor 避免异步测试不稳定：

```java
Executor directExecutor = Runnable::run;
```

测试行为：

- `pathResolveService.resolve("知识库/目录A")` 成功。
- `exportService.create(...)` 返回 `exp_001`。
- `exportService.get("exp_001")` 返回 `SUCCESS`、`totalDocs=2`、`exportedDocs=2`、`failedDocs=0`、`outputDirectory=tempDir`。
- `documentMapper.findByJobIdAndStatuses("exp_001", SUCCESS/SKIPPED)` 返回两个文档。
- `documentMapper.findByJobIdAndStatuses("exp_001", FAILED)` 返回空。
- `packageService.packageExport(...)` 返回 zip 路径。
- 最终 Mapper 中任务状态更新为 `SUCCESS`。

断言：

```java
DocumentDeliveryCreateResponse response = service.create(request);
assertThat(response.deliveryId()).startsWith("del_");

DocumentDeliveryJob saved = mapper.findByDeliveryId(response.deliveryId());
assertThat(saved.getStatus()).isEqualTo(DocumentDeliveryStatus.SUCCESS);
assertThat(saved.getExportJobId()).isEqualTo("exp_001");
assertThat(saved.getPackageSizeBytes()).isEqualTo(1024L);
```

- [ ] **Step 2: 写失败测试：下载未完成**

插入 `PENDING` 任务后调用 `download(deliveryId)`，断言：

```java
assertThatThrownBy(() -> service.download("del_pending"))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("文档交付包尚未准备完成");
```

- [ ] **Step 3: 写失败测试：`FORCE_REFRESH` 暂不支持**

创建请求 `refreshPolicy=FORCE_REFRESH`，断言任务失败或直接抛出：

```java
assertThatThrownBy(() -> service.create(request))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("FORCE_REFRESH");
```

第一版建议在创建阶段直接拒绝 `FORCE_REFRESH`，避免创建一个注定失败的异步任务。

- [ ] **Step 4: 运行测试确认失败**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DocumentDeliveryServiceImplTests" test
```

Expected: 编译失败，服务实现不存在。

- [ ] **Step 5: 实现交付服务**

实现要点：

- `create` 校验 `FORCE_REFRESH`，暂时抛出 `DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED`。
- 创建 `deliveryId`，格式 `del_yyyyMMddHHmmss_xxxxxx`。
- 创建 `DocumentDeliveryJob`，状态 `PENDING`。
- 使用 `CompletableFuture.runAsync(() -> runDelivery(deliveryId), executor)`。
- `runDelivery` 按顺序更新状态：`RESOLVING`、`EXPORTING`、`PACKAGING`、`SUCCESS`。
- `EXPORTING` 阶段调用现有导出服务：

```java
DingtalkMarkdownExportCreateRequest exportRequest = new DingtalkMarkdownExportCreateRequest();
exportRequest.setWikiPath(job.getSourcePath());
exportRequest.setIncludeSubfolders(job.getIncludeSubfolders());
exportRequest.setOutputDirectory(resolveOutputDirectory(job));
DingtalkMarkdownExportCreateResponse exportResponse = exportService.create(exportRequest);
```

- 第一版 `resolveOutputDirectory(job)` 可以使用配置默认导出目录；如果当前配置没有全局默认目录，则在计划执行时新增 `document.delivery.output-directory` 配置。不要让外部请求传任意输出目录。
- 等待导出完成时轮询 `exportService.get(exportJobId)`，直到状态是 `SUCCESS`、`PARTIAL_SUCCESS`、`FAILED`。轮询间隔 2 秒，最多等待 `dingtalk.export.job-timeout-seconds`。
- 查询 `SUCCESS`、`SKIPPED` 和 `FAILED` 文档，调用打包服务。
- `download` 只允许 `SUCCESS`，且 `packagePath` 必须存在。

- [ ] **Step 6: 新增或复用线程池**

优先在 `DingtalkExportConfig` 中新增：

```java
@Bean("documentDeliveryExecutor")
public Executor documentDeliveryExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(2);
    executor.setMaxPoolSize(4);
    executor.setQueueCapacity(100);
    executor.setThreadNamePrefix("document-delivery-");
    executor.initialize();
    return executor;
}
```

- [ ] **Step 7: 运行测试确认通过**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DocumentDeliveryServiceImplTests" test
```

Expected: PASS。

- [ ] **Step 8: 提交**

```powershell
git add src/main/java/com/example/dataplatform/documentdelivery src/main/java/com/example/dataplatform/config/DingtalkExportConfig.java src/test/java/com/example/dataplatform/documentdelivery/service/impl/DocumentDeliveryServiceImplTests.java
git commit -m "feat: orchestrate document delivery jobs"
```

---

### Task 7: Controller 下载行为和 OpenAPI 回归

**Files:**
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/controller/DocumentDeliveryController.java`
- Modify: `src/test/java/com/example/dataplatform/documentdelivery/controller/DocumentDeliveryControllerTests.java`
- Modify: `src/test/java/com/example/dataplatform/dingtalk/controller/OpenApiDocumentationTests.java`

**Interfaces:**
- Consumes: `DocumentDeliveryService.download(String deliveryId): DocumentDeliveryDownload`
- Produces: 下载响应 `Content-Type: application/zip`
- Produces: 下载响应 `Content-Disposition: attachment; filename="<deliveryId>.zip"`

- [ ] **Step 1: 写失败测试：下载 zip**

在 Controller 测试中创建临时 zip 文件，mock service：

```java
@Test
void downloadsReadyPackage() throws Exception {
    Path packagePath = Files.createTempFile("del_001", ".zip");
    Files.write(packagePath, new byte[] {1, 2, 3});
    when(deliveryService.download("del_001"))
            .thenReturn(new DocumentDeliveryDownload(packagePath, "del_001.zip", 3L));

    mockMvc.perform(get("/api/document-deliveries/del_001/download"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"del_001.zip\""))
            .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, 3L))
            .andExpect(content().bytes(new byte[] {1, 2, 3}));
}
```

- [ ] **Step 2: 写 OpenAPI 回归测试**

在 `OpenApiDocumentationTests` 中断言 `/api/document-deliveries`、`/api/document-deliveries/{deliveryId}`、`/api/document-deliveries/{deliveryId}/download` 出现在 OpenAPI JSON 中。

- [ ] **Step 3: 运行测试确认失败**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DocumentDeliveryControllerTests,OpenApiDocumentationTests" test
```

Expected: 下载 Content-Type 或 OpenAPI 断言失败。

- [ ] **Step 4: 调整下载响应**

Controller 下载方法使用：

```java
return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType("application/zip"))
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + download.filename() + "\"")
        .contentLength(download.sizeBytes())
        .body(new FileSystemResource(download.path()));
```

- [ ] **Step 5: 运行测试确认通过**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DocumentDeliveryControllerTests,OpenApiDocumentationTests" test
```

Expected: PASS。

- [ ] **Step 6: 提交**

```powershell
git add src/main/java/com/example/dataplatform/documentdelivery/controller/DocumentDeliveryController.java src/test/java/com/example/dataplatform/documentdelivery/controller/DocumentDeliveryControllerTests.java src/test/java/com/example/dataplatform/dingtalk/controller/OpenApiDocumentationTests.java
git commit -m "feat: expose document delivery download api"
```

---

### Task 8: 集成验证和开发文档

**Files:**
- Create: `docs/dev/document-delivery-module.md`
- Modify: `README.md`

**Interfaces:**
- Consumes: 所有前置任务的接口。
- Produces: 中文开发说明文档。

- [ ] **Step 1: 写中文开发文档**

`docs/dev/document-delivery-module.md` 内容包含：

- 模块目标。
- 三个对外接口。
- 状态流转。
- 与钉钉导出模块的关系。
- zip 打包规则。
- 常见错误码。
- 本地测试命令。

- [ ] **Step 2: 更新 README**

在 README 的 Documents 区域增加：

```markdown
- 文档交付模块说明：`docs/dev/document-delivery-module.md`
```

- [ ] **Step 3: 运行全量测试**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd test
```

Expected: PASS。

- [ ] **Step 4: 检查工作区**

Run:

```powershell
git status --short
```

Expected: 只出现本任务文档改动，或没有未预期文件。

- [ ] **Step 5: 提交**

```powershell
git add docs/dev/document-delivery-module.md README.md
git commit -m "docs: document document delivery module"
```

---

## 自检结果

- Spec 覆盖：创建、查询、下载、路径解析、复用导出、zip 打包、状态持久化、错误码、验收标准均已映射到任务。
- 未纳入第一版：Wiki 分类、RAG、全文搜索、权限、定时清理，均按 Spec 明确排除。
- 占位符扫描：计划中不使用待补充占位；`FORCE_REFRESH` 的第一版行为明确为暂不支持并返回错误码。
- 类型一致性：`deliveryId`、`sourceType`、`refreshPolicy`、`DocumentDeliveryStatus`、`DocumentPackageResult`、`DocumentDeliveryDownload` 在任务间名称保持一致。

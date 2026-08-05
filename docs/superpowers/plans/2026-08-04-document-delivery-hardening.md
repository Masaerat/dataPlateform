# 文档交付模块稳定化 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在保留 `REFRESH_IF_STALE` 主链路的前提下，使文档交付模块能够安全、稳定地供多个外部系统调用。

**Architecture:** 交付接口通过客户端身份上下文隔离任务，以客户端幂等键控制重复请求；钉钉导出使用任务级临时目录和不可变版本缓存，成功后原子发布；任务恢复、过期清理和安全策略分别由独立服务负责。Document Delivery 继续负责编排，DingTalk Export 继续负责远端同步和本地导出。

**Tech Stack:** Java 21、Spring Boot 3.5、Spring MVC、MyBatis、Flyway、MySQL/H2、JUnit 5、Mockito、AssertJ。

## Global Constraints

- 所有设计文档、计划、JavaDoc 和业务提示使用中文；外部协议字段、错误码和类名保持英文。
- 当前阶段只支持 `REFRESH_IF_STALE`；`USE_CACHE` 和 `FORCE_REFRESH` 必须明确拒绝。
- 外部响应不得返回 `packagePath`、`exportJobId`、API Key 或服务器内部路径。
- 已发布文档缓存不可修改；任何刷新先写临时目录，成功后原子发布。
- 任务、幂等键和下载权限必须按 `clientId` 隔离。
- API Key 仅允许通过 HTTPS 传输，数据库只保存 SHA-256 摘要。
- 每个任务遵循测试先行：先看到目标测试失败，再实现最小改动并运行完整相关测试。
- 不实现 Wiki 分类、RAG、全文搜索、前端页面、`USE_CACHE` 或 `FORCE_REFRESH`。

---

## 文件结构

新增或调整的主要单元：

- `documentdelivery/security`：客户端凭证校验和请求身份上下文。
- `documentdelivery/idempotency`：请求规范化、指纹和幂等冲突判断。
- `dingtalk/service/cache`：临时目录、不可变缓存发布和条件同步状态更新。
- `documentdelivery/service/impl/SafeZipEntryNamePolicy.java`：ZIP 条目名称安全策略。
- `documentdelivery/recovery`：启动时终结遗留任务和线程池拒绝处理。
- `documentdelivery/cleanup`：ZIP 过期、临时目录和无引用缓存清理。
- `dingtalk/security`：外部下载地址校验和附件容量控制。

---

### Task 1: 固定刷新策略和外部响应契约

**Files:**
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/service/impl/DocumentDeliveryServiceImpl.java`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/domain/vo/DocumentDeliveryJobResponse.java`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/controller/DocumentDeliveryController.java`
- Modify: `src/main/java/com/example/dataplatform/common/exception/ErrorCode.java`
- Modify: `src/main/java/com/example/dataplatform/common/exception/GlobalExceptionHandler.java`
- Test: `src/test/java/com/example/dataplatform/documentdelivery/service/impl/DocumentDeliveryServiceImplTests.java`
- Test: `src/test/java/com/example/dataplatform/documentdelivery/controller/DocumentDeliveryControllerTests.java`

**Interfaces:**
- Consumes: `DocumentDeliveryCreateRequest.refreshPolicy`、`DocumentDeliveryJob.errorCode/errorMessage`。
- Produces: 只接受 `REFRESH_IF_STALE` 的创建接口；不含内部路径的 `DocumentDeliveryJobResponse`；`202 Accepted` 创建响应。

- [x] **Step 1: 编写刷新策略失败测试**

```java
@Test
void rejectsUseCacheInCurrentVersion() {
    DocumentDeliveryCreateRequest request = request("知识库/目录");
    request.setRefreshPolicy(DocumentRefreshPolicy.USE_CACHE);

    assertThatThrownBy(() -> service.create(request))
            .isInstanceOfSatisfying(BusinessException.class, exception ->
                    assertThat(exception.getErrorCode())
                            .isEqualTo(ErrorCode.DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED));
    verifyNoInteractions(exportService);
}
```

- [x] **Step 2: 编写外部响应字段测试**

```java
mockMvc.perform(get("/api/document-deliveries/del_001"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.errorCode").value("DOCUMENT_DELIVERY_PATH_NOT_FOUND"))
        .andExpect(jsonPath("$.errorMessage").isNotEmpty())
        .andExpect(jsonPath("$.packagePath").doesNotExist())
        .andExpect(jsonPath("$.exportJobId").doesNotExist());
```

- [x] **Step 3: 运行测试并确认失败**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=DocumentDeliveryServiceImplTests,DocumentDeliveryControllerTests test
```

Expected: `USE_CACHE` 未被拒绝、响应缺少结构化错误或仍包含内部字段而失败。

- [x] **Step 4: 实现唯一支持策略和响应收敛**

在 `create` 开头统一判断：

```java
DocumentRefreshPolicy policy = request.getRefreshPolicy() == null
        ? DocumentRefreshPolicy.REFRESH_IF_STALE
        : request.getRefreshPolicy();
if (policy != DocumentRefreshPolicy.REFRESH_IF_STALE) {
    throw new BusinessException(
            ErrorCode.DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED,
            "当前版本仅支持 REFRESH_IF_STALE"
    );
}
```

从 `DocumentDeliveryJobResponse` 删除 `packagePath` 和 `exportJobId`，增加：

```java
private String errorCode;
private String errorMessage;
```

创建接口改为 `ResponseEntity.accepted()`，设置：

```http
Location: /api/document-deliveries/{deliveryId}
```

- [x] **Step 5: 运行相关测试**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=DocumentDeliveryServiceImplTests,DocumentDeliveryControllerTests,OpenApiDocumentationTests test
```

Expected: 全部通过。

- [x] **Step 6: 提交**

```powershell
git add src/main/java/com/example/dataplatform/documentdelivery src/main/java/com/example/dataplatform/common/exception src/test/java/com/example/dataplatform/documentdelivery src/test/java/com/example/dataplatform/dingtalk/controller/OpenApiDocumentationTests.java
git commit -m "feat: tighten document delivery api contract"
```

---

### Task 2: 保护 ZIP 条目和半成品文件

**Files:**
- Create: `src/main/java/com/example/dataplatform/documentdelivery/service/impl/SafeZipEntryNamePolicy.java`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/service/impl/ZipDocumentPackageService.java`
- Modify: `src/main/java/com/example/dataplatform/common/exception/ErrorCode.java`
- Create: `src/test/java/com/example/dataplatform/documentdelivery/service/impl/SafeZipEntryNamePolicyTests.java`
- Modify: `src/test/java/com/example/dataplatform/documentdelivery/service/impl/ZipDocumentPackageServiceTests.java`

**Interfaces:**
- Consumes: `DingtalkExportDocument.sourcePathJson`、`docName`、`dentryUuid`。
- Produces: `String SafeZipEntryNamePolicy.entryName(DingtalkExportDocument document, Path relativeFile)`；临时 ZIP 原子发布。

- [x] **Step 1: 编写恶意路径和重名测试**

```java
@ParameterizedTest
@ValueSource(strings = {"..", ".", "/absolute", "C:\\absolute", "a/../../b"})
void neverProducesTraversalEntry(String segment) {
    DingtalkExportDocument document = documentWithPath(segment, "README.md");
    String entry = policy.entryName(document, Path.of("README.md"));

    assertThat(entry).doesNotStartWith("/");
    assertThat(entry).doesNotContain("../", "..\\");
    assertThat(Path.of(entry).isAbsolute()).isFalse();
}
```

增加两个文档清洗后同名时仍能同时进入 ZIP 的测试，断言两个条目名称不同且均可读取。

- [x] **Step 2: 运行测试并确认失败**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=SafeZipEntryNamePolicyTests,ZipDocumentPackageServiceTests test
```

Expected: 策略类不存在或 ZIP 出现危险/重复条目而失败。

- [x] **Step 3: 实现 ZIP 条目策略**

`SafeZipEntryNamePolicy` 必须逐段调用强化后的 `SafePathUtil.sanitizeName`，把 `.`、`..`、空段替换为 `untitled`，去除盘符和开头分隔符。清洗冲突时使用：

```text
{cleanName}-{dentryUuid前8位}
```

最终返回前执行：

```java
if (entry.startsWith("/") || entry.contains("../") || entry.contains("..\\")) {
    throw new BusinessException(ErrorCode.DOCUMENT_DELIVERY_UNSAFE_PATH, "ZIP 条目路径不安全");
}
```

- [x] **Step 4: 使用 `.part` 文件生成 ZIP**

`packageExport` 写入：

```text
{deliveryId}.zip.part
```

关闭 `ZipOutputStream` 后使用 `Files.move` 加 `ATOMIC_MOVE` 和 `REPLACE_EXISTING` 发布；文件系统不支持原子移动时退化为同目录 `REPLACE_EXISTING`。异常路径删除 `.part`。

- [x] **Step 5: 运行测试**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=SafePathUtilTests,SafeZipEntryNamePolicyTests,ZipDocumentPackageServiceTests test
```

Expected: 全部通过。

- [x] **Step 6: 提交**

```powershell
git add src/main/java/com/example/dataplatform/common/util/SafePathUtil.java src/main/java/com/example/dataplatform/common/exception/ErrorCode.java src/main/java/com/example/dataplatform/documentdelivery/service/impl src/test/java/com/example/dataplatform/common/util src/test/java/com/example/dataplatform/documentdelivery/service/impl
git commit -m "fix: secure document delivery zip entries"
```

---

### Task 3: 将文档缓存改为临时写入和不可变发布

**Files:**
- Create: `src/main/java/com/example/dataplatform/dingtalk/service/cache/ImmutableDocumentCachePublisher.java`
- Create: `src/main/java/com/example/dataplatform/dingtalk/domain/internal/PublishedDocumentCache.java`
- Modify: `src/main/java/com/example/dataplatform/component/file/LocalExportWriter.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/domain/internal/DingtalkDocumentExportPlan.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentIncrementalPlanner.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentExportWorker.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkMarkdownExportServiceImpl.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/mapper/DingtalkDocumentSyncStateMapper.java`
- Modify: `src/main/resources/mapper/DingtalkDocumentSyncStateMapper.xml`
- Create: `src/test/java/com/example/dataplatform/dingtalk/service/cache/ImmutableDocumentCachePublisherTests.java`
- Modify: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentIncrementalPlannerTests.java`
- Modify: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentExportWorkerTests.java`
- Modify: `src/test/java/com/example/dataplatform/dingtalk/mapper/DingtalkDocumentSyncStateMapperTests.java`

**Interfaces:**
- Consumes: 任务输出根目录、`jobId`、`dentryUuid`、远端版本、远端更新时间和已完成临时目录。
- Produces: `PublishedDocumentCache publish(...)`；`int updateIfNotOlder(DingtalkDocumentSyncState state)`。

- [x] **Step 1: 编写导出失败保留旧缓存测试**

创建包含旧 `README.md` 的缓存目录，让钉钉导出抛出异常，然后断言：

```java
assertThat(oldCache.resolve("README.md")).hasContent("旧版本");
assertThat(document.getStatus()).isEqualTo(DingtalkExportDocumentStatus.FAILED);
```

- [x] **Step 2: 编写并发发布和旧版本回退测试**

并发发布同一 `dentryUuid` 的两个版本，断言两个任务使用不同 staging 路径；先发布新版本、后提交旧版本同步状态，断言数据库仍指向新版本。

- [x] **Step 3: 运行测试并确认失败**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=ImmutableDocumentCachePublisherTests,DingtalkDocumentIncrementalPlannerTests,DingtalkDocumentExportWorkerTests,DingtalkDocumentSyncStateMapperTests test
```

Expected: 旧缓存被删除、发布目录冲突或旧状态覆盖新状态而失败。

- [x] **Step 4: 分离 `SKIPPED` 路径和 `PENDING` 输出路径**

`DingtalkDocumentExportPlan` 只有 `SKIPPED` 才携带已发布 `localPath`。`PENDING` 不再把旧 `localPath` 传入 worker。worker 统一写入：

```text
{outputRoot}/.staging/{jobId}/{dentryUuid}
```

- [x] **Step 5: 实现缓存发布器**

定义：

```java
public record PublishedDocumentCache(Path path, String versionKey) {}

public PublishedDocumentCache publish(
        Path stagingDirectory,
        Path cacheRoot,
        String workspaceName,
        String dentryUuid,
        String remoteVersion,
        LocalDateTime remoteUpdatedAt) {
    // 校验 README.md 和 manifest.json 后，在同一文件系统内原子移动。
}
```

发布目录必须位于 `cacheRoot` 内，并验证 manifest 的 `dentryUuid`。

- [x] **Step 6: 实现条件同步状态更新**

新增 mapper 方法：

```java
int updateIfNotOlder(DingtalkDocumentSyncState state);
```

MySQL/H2 兼容 SQL 使用明确条件：当前更新时间早于传入值，或者更新时间相同且版本一致。不存在记录时插入；并发插入遇到唯一约束后重新执行条件更新。

- [x] **Step 7: 运行导出模块测试**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest='com.example.dataplatform.dingtalk.*' test
```

Expected: 全部通过，容量 Smoke Test 按原配置跳过。

- [x] **Step 8: 提交**

```powershell
git add src/main/java/com/example/dataplatform/component/file src/main/java/com/example/dataplatform/dingtalk src/main/resources/mapper/DingtalkDocumentSyncStateMapper.xml src/test/java/com/example/dataplatform/dingtalk
git commit -m "feat: publish immutable dingtalk document cache"
```

---

### Task 4: 增加任务恢复、拒绝处理和可取消超时

**Files:**
- Create: `src/main/java/com/example/dataplatform/documentdelivery/recovery/DocumentDeliveryRecoveryService.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/recovery/DocumentDeliveryRecoveryRunner.java`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/mapper/DocumentDeliveryJobMapper.java`
- Modify: `src/main/java/com/example/dataplatform/common/exception/ErrorCode.java`
- Modify: `src/main/java/com/example/dataplatform/common/exception/GlobalExceptionHandler.java`
- Modify: `src/main/resources/mapper/DocumentDeliveryJobMapper.xml`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/service/impl/DocumentDeliveryServiceImpl.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentTaskScheduler.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentExportWorker.java`
- Modify: `src/main/java/com/example/dataplatform/common/exception/ErrorCode.java`
- Modify: `src/main/java/com/example/dataplatform/common/exception/GlobalExceptionHandler.java`
- Create: `src/test/java/com/example/dataplatform/documentdelivery/recovery/DocumentDeliveryRecoveryServiceTests.java`
- Modify: `src/test/java/com/example/dataplatform/documentdelivery/controller/DocumentDeliveryControllerTests.java`
- Modify: `src/test/java/com/example/dataplatform/documentdelivery/service/impl/DocumentDeliveryServiceImplTests.java`
- Modify: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentTaskSchedulerTests.java`
- Modify: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentExportWorkerTests.java`

**Interfaces:**
- Consumes: 超过恢复阈值的非终态任务、线程池提交结果、文档取消信号。
- Produces: `int failInterruptedJobs(LocalDateTime cutoff)`；错误码 `DOCUMENT_DELIVERY_INTERRUPTED` 和 `DOCUMENT_DELIVERY_BUSY`。

- [x] **Step 1: 编写启动恢复 mapper 和 service 测试**

插入 `PENDING`、`EXPORTING`、`SUCCESS` 三条任务，调用恢复服务后断言前两条变为 `FAILED/DOCUMENT_DELIVERY_INTERRUPTED`，成功任务保持不变。

- [x] **Step 2: 编写线程池拒绝测试**

使用总是抛出 `RejectedExecutionException` 的 executor，调用 `create` 后断言数据库任务已变为 `FAILED`，异常错误码为 `DOCUMENT_DELIVERY_BUSY`，对外接口返回 HTTP 503。单篇文档 executor 拒绝时，该文档也必须进入失败终态。

- [x] **Step 3: 编写超时停止写入测试**

worker 在受控阻塞点等待，触发超时后释放阻塞，断言取消信号阻止后续 `writer.writeDocument` 和缓存发布。并发文档超时时，一个尚未退出的 worker 不能阻塞其他文档收到取消信号。

- [x] **Step 4: 运行测试并确认失败**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=DocumentDeliveryRecoveryServiceTests,DocumentDeliveryServiceImplTests,DingtalkDocumentTaskSchedulerTests test
```

Expected: 缺少恢复查询、拒绝后仍为 `PENDING` 或超时 worker 继续写文件而失败。

- [x] **Step 5: 实现恢复和拒绝处理**

mapper 增加：

```java
int failNonTerminalJobsUpdatedBefore(
        @Param("cutoff") LocalDateTime cutoff,
        @Param("errorCode") String errorCode,
        @Param("message") String message,
        @Param("finishedAt") LocalDateTime finishedAt);
```

`ApplicationRunner` 在启动完成后调用一次。`create` 捕获 `RejectedExecutionException`，先持久化失败状态再抛出 `DOCUMENT_DELIVERY_BUSY`。

- [x] **Step 6: 实现 cooperative cancellation**

调度器为每篇文档创建 `AtomicBoolean cancelled`，超时路径置为 `true`。worker 在准备目录、提交钉钉任务、轮询、下载附件和发布缓存前调用：

```java
if (cancelled.get() || Thread.currentThread().isInterrupted()) {
    throw new CancellationException("文档导出已取消");
}
```

调度器通过原子终态仲裁保证超时和成功只有一方可以落库。超时线程只发送取消信号，不阻塞 JDK 全局超时调度线程；最终仍等待实际 worker 终止后再返回，不允许超时包装 future 先于 worker 完成最终收尾。

- [x] **Step 7: 运行相关测试并提交**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=DocumentDeliveryRecoveryServiceTests,DocumentDeliveryServiceImplTests,DingtalkDocumentTaskSchedulerTests,DingtalkDocumentExportWorkerTests test
```

Expected: 全部通过。

```powershell
git add src/main/java/com/example/dataplatform/documentdelivery src/main/java/com/example/dataplatform/dingtalk src/main/java/com/example/dataplatform/common/exception/ErrorCode.java src/main/resources/mapper src/test/java/com/example/dataplatform/documentdelivery src/test/java/com/example/dataplatform/dingtalk
git commit -m "feat: recover interrupted document delivery jobs"
```

---

### Task 5: 增加多系统客户端鉴权和任务归属

**Files:**
- Create: `src/main/resources/db/migration/V4__add_document_delivery_clients.sql`
- Create: `src/main/resources/db/migration/V5__split_document_delivery_client_paths.sql`
- Create: `src/main/resources/db/migration/V6__enforce_document_delivery_job_ownership.sql`
- Create: `src/main/resources/db/migration/V7__reserve_legacy_document_delivery_client.sql`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/security/DocumentDeliveryClient.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/security/DocumentDeliveryClientMapper.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/security/DocumentDeliveryClientPathMapper.java`
- Create: `src/main/resources/mapper/DocumentDeliveryClientMapper.xml`
- Create: `src/main/resources/mapper/DocumentDeliveryClientPathMapper.xml`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/security/ClientRequestContext.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/security/ClientApiKeyVerifier.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/security/ClientAuthenticationFilter.java`
- Create: `src/main/java/com/example/dataplatform/config/DocumentDeliveryWebConfig.java`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/domain/entity/DocumentDeliveryJob.java`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/mapper/DocumentDeliveryJobMapper.java`
- Modify: `src/main/resources/mapper/DocumentDeliveryJobMapper.xml`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/service/impl/DocumentDeliveryServiceImpl.java`
- Modify: `src/main/java/com/example/dataplatform/common/exception/ErrorCode.java`
- Modify: `src/main/java/com/example/dataplatform/common/exception/GlobalExceptionHandler.java`
- Modify: `src/main/java/com/example/dataplatform/config/MyBatisConfig.java`
- Create: `src/test/java/com/example/dataplatform/documentdelivery/security/ClientAuthenticationFilterTests.java`
- Modify: `src/test/java/com/example/dataplatform/documentdelivery/controller/DocumentDeliveryControllerTests.java`
- Modify: `src/test/java/com/example/dataplatform/documentdelivery/mapper/DocumentDeliveryJobMapperTests.java`
- Create: `src/test/java/com/example/dataplatform/documentdelivery/mapper/DocumentDeliveryMigrationTests.java`
- Modify: `src/test/java/com/example/dataplatform/documentdelivery/recovery/DocumentDeliveryRecoveryServiceTests.java`
- Create: `src/test/java/com/example/dataplatform/documentdelivery/security/DocumentDeliveryAuthenticationIntegrationTests.java`

**Interfaces:**
- Consumes: `X-Client-Id`、`X-Api-Key` 和客户端数据库记录。
- Produces: `ClientRequestContext.requireClientId()`；`DocumentDeliveryClientPathMapper.findAllowedPathPrefixesByClientId(clientId)`；按 `deliveryId + clientId` 查询任务。

- [x] **Step 1: 编写迁移和 mapper 测试**

断言 `document_delivery_client` 可以按 `client_id` 查询；`document_delivery_client_path` 可以返回同一客户端的多条路径；客户端表不再包含旧路径字段；V4 单路径数据可自动迁移；`legacy` 客户端存在且停用；并断言 `document_delivery_job.client_id` 非空、有 `(client_id, delivery_id)` 索引和客户端外键。

- [x] **Step 2: 编写鉴权过滤器测试**

覆盖四种情况：缺少请求头返回 401、错误 Key 返回 401、停用客户端返回 403、正确凭证进入 Controller。测试响应使用稳定错误码，并覆盖 context path 和矩阵参数不能绕过过滤器。

使用完整 Spring 上下文验证生产 `FilterRegistrationBean`、MyBatis Mapper 和 Flyway 装配：无凭证被过滤器拒绝，正确凭证只执行一次 Controller 调用。

增加路径范围测试：同一客户端允许 `知识库A/研发部` 和 `知识库B/产品部` 时，两条路径及其子目录都可以创建任务；其他路径、相似字符串前缀、`.`、`..` 返回 403；没有路径权限时默认返回 403。

- [x] **Step 3: 编写跨客户端隔离测试**

客户端 A 创建任务后，客户端 B 查询和下载同一 `deliveryId` 均返回 404；客户端 A 正常查询和下载。

- [x] **Step 4: 运行测试并确认失败**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=ClientAuthenticationFilterTests,DocumentDeliveryControllerTests,DocumentDeliveryJobMapperTests test
```

Expected: 表、过滤器或按客户端查询能力不存在而失败。

- [x] **Step 5: 实现客户端身份存储和校验**

API Key verifier 使用：

```java
MessageDigest digest = MessageDigest.getInstance("SHA-256");
byte[] actual = digest.digest(apiKey.getBytes(StandardCharsets.UTF_8));
boolean matched = MessageDigest.isEqual(actual, HexFormat.of().parseHex(client.getApiKeyHash()));
```

过滤器只拦截 `/api/document-deliveries/**`，成功后只把 `clientId` 放入 request attribute，由 request-scoped `ClientRequestContext` 读取。路径权限由业务服务独立查询，过滤器不承担授权数据加载。

- [x] **Step 6: 实现任务归属查询和多路径授权**

mapper 方法改为：

```java
DocumentDeliveryJob findByDeliveryIdAndClientId(
        @Param("deliveryId") String deliveryId,
        @Param("clientId") String clientId);
```

创建任务写入当前 `clientId`；查询、下载和 `requireJob` 必须使用当前 `clientId`。V5 先把 V4 的单路径历史数据迁移到 `document_delivery_client_path`，再删除客户端表旧路径字段。V6 创建停用的 `legacy` 客户端并增加任务归属外键，V7 强制重置可能冲突的同名客户端为系统保留且停用。创建前查询当前客户端全部路径，按规范化后的 `/` 完整路径段匹配任意前缀；不能使用简单字符串 `startsWith`，不能接受 `.`、`..`，没有路径记录时默认拒绝。不要提供无归属校验的 Controller 调用路径。

- [x] **Step 7: 运行测试并提交**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=ClientAuthenticationFilterTests,DocumentDeliveryAuthenticationIntegrationTests,DocumentDeliveryControllerTests,DocumentDeliveryServiceImplTests,DocumentDeliveryJobMapperTests,DocumentDeliveryMigrationTests,DocumentDeliveryRecoveryServiceTests test
```

Expected: 全部通过。

```powershell
git add docs/superpowers/specs/2026-08-04-document-delivery-hardening-design.md docs/superpowers/plans/2026-08-04-document-delivery-hardening.md src/main/resources/db/migration/V4__add_document_delivery_clients.sql src/main/resources/db/migration/V5__split_document_delivery_client_paths.sql src/main/resources/db/migration/V6__enforce_document_delivery_job_ownership.sql src/main/resources/db/migration/V7__reserve_legacy_document_delivery_client.sql src/main/resources/mapper src/main/java/com/example/dataplatform/common/exception/ErrorCode.java src/main/java/com/example/dataplatform/common/exception/GlobalExceptionHandler.java src/main/java/com/example/dataplatform/config/MyBatisConfig.java src/main/java/com/example/dataplatform/config/DocumentDeliveryWebConfig.java src/main/java/com/example/dataplatform/documentdelivery src/test/java/com/example/dataplatform/documentdelivery
git commit -m "feat: isolate document deliveries by client"
```

---

### Task 6: 增加客户端级幂等创建

**Files:**
- Create: `src/main/java/com/example/dataplatform/documentdelivery/idempotency/DocumentDeliveryRequestFingerprint.java`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/controller/DocumentDeliveryController.java`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/service/DocumentDeliveryService.java`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/service/impl/DocumentDeliveryServiceImpl.java`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/domain/entity/DocumentDeliveryJob.java`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/mapper/DocumentDeliveryJobMapper.java`
- Modify: `src/main/resources/mapper/DocumentDeliveryJobMapper.xml`
- Create: `src/main/resources/db/migration/V8__add_document_delivery_idempotency.sql`
- Create: `src/test/java/com/example/dataplatform/documentdelivery/idempotency/DocumentDeliveryRequestFingerprintTests.java`
- Modify: `src/test/java/com/example/dataplatform/documentdelivery/service/impl/DocumentDeliveryServiceImplTests.java`
- Modify: `src/test/java/com/example/dataplatform/documentdelivery/controller/DocumentDeliveryControllerTests.java`
- Modify: `src/test/java/com/example/dataplatform/documentdelivery/mapper/DocumentDeliveryJobMapperTests.java`
- Modify: `src/test/java/com/example/dataplatform/documentdelivery/mapper/DocumentDeliveryMigrationTests.java`
- Modify: `src/test/java/com/example/dataplatform/documentdelivery/recovery/DocumentDeliveryRecoveryServiceTests.java`
- Modify: `src/test/java/com/example/dataplatform/documentdelivery/security/ClientAuthenticationFilterTests.java`
- Modify: `src/test/java/com/example/dataplatform/documentdelivery/security/DocumentDeliveryAuthenticationIntegrationTests.java`

**Interfaces:**
- Consumes: `Idempotency-Key`、客户端 ID 和创建请求。
- Produces: `String fingerprint(DocumentDeliveryCreateRequest request)`；相同请求复用任务、冲突请求返回 409。

- [x] **Step 1: 编写规范化指纹测试**

断言 `includeSubfolders=null` 与 `true` 生成相同指纹，`refreshPolicy=null` 与 `REFRESH_IF_STALE` 生成相同指纹，路径或递归选项变化时指纹不同。

- [x] **Step 2: 编写重复和冲突请求测试**

```java
DocumentDeliveryCreateResponse first = service.create("key-001", request);
DocumentDeliveryCreateResponse repeated = service.create("key-001", request);

assertThat(repeated.getDeliveryId()).isEqualTo(first.getDeliveryId());
verify(exportService, times(1)).create(any());
```

相同 Key 配不同路径时断言 `DOCUMENT_DELIVERY_IDEMPOTENCY_CONFLICT`。

补充验证不同客户端可复用相同 Key、大小写不同的 Key 按统一规范复用、非 ASCII Key 被拒绝、缺少 Header 返回 400、冲突返回 409，以及数据库联合唯一约束。

- [x] **Step 3: 运行测试并确认失败**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=DocumentDeliveryRequestFingerprintTests,DocumentDeliveryServiceImplTests test
```

Expected: 指纹组件和幂等查询不存在而失败。

- [x] **Step 4: 实现唯一约束和竞争处理**

新增 `V8__add_document_delivery_idempotency.sql`，增加：

```sql
UNIQUE KEY uk_delivery_client_idempotency (client_id, idempotency_key)
```

service 先查询已有记录；并发插入遇到唯一约束时重新查询。已有指纹一致则返回原任务，不一致则抛出冲突。

`Idempotency-Key` 去除首尾空白并使用 `Locale.ROOT` 统一转为小写，最大长度为 128 个字符，只允许 `[A-Za-z0-9._:-]`，保证 MySQL 与 H2 在默认排序规则不同时仍具有一致语义。V8 为历史任务回填 `legacy-{deliveryId}` 和 64 位零指纹，再建立联合唯一索引。

- [x] **Step 5: 运行测试并提交**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=DocumentDeliveryRequestFingerprintTests,DocumentDeliveryServiceImplTests,DocumentDeliveryControllerTests,DocumentDeliveryJobMapperTests test
```

Expected: 全部通过。

实际验证：定向测试 40 个、文档交付模块测试 68 个、全量测试 142 个均通过；全量测试中 1 个容量测试按配置跳过。独立复审未发现 Critical，提出的 Key 跨数据库一致性和历史迁移断言问题均已修复。

```powershell
git add src/main/java/com/example/dataplatform/documentdelivery src/main/resources/db/migration/V8__add_document_delivery_idempotency.sql src/main/resources/mapper/DocumentDeliveryJobMapper.xml src/test/java/com/example/dataplatform/documentdelivery
git commit -m "feat: make document delivery creation idempotent"
```

---

### Task 7: 移除仓库密钥并限制远程附件下载

**Files:**
- Modify: `src/main/resources/application.yml`
- Modify: `src/main/java/com/example/dataplatform/config/DingtalkExportProperties.java`
- Create: `src/main/java/com/example/dataplatform/dingtalk/security/SafeRemoteDownloadPolicy.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentExportWorker.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/client/DingtalkHttpClient.java`
- Create: `src/test/java/com/example/dataplatform/dingtalk/security/SafeRemoteDownloadPolicyTests.java`
- Modify: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentExportWorkerTests.java`
- Modify: `src/test/java/com/example/dataplatform/dingtalk/client/DingtalkHttpClientTests.java`
- Modify: `docs/dev/dingtalk-export-module.md`

**Interfaces:**
- Consumes: 候选 HTTPS URI、允许主机集合、DNS 解析结果和附件大小。
- Produces: `URI validate(URI candidate)`；不安全链接只保留原链接并产生 warning。

- [x] **Step 1: 编写 URL 安全测试**

覆盖 `http`、localhost、`127.0.0.1`、`169.254.169.254`、RFC1918 私网、非允许主机、允许 HTTPS 主机和重定向到私网七类场景。

- [x] **Step 2: 编写超大附件测试**

模拟响应 `Content-Length` 超过配置值和流式读取超过配置值，均断言停止下载并返回安全 warning。

- [x] **Step 3: 运行测试并确认失败**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=SafeRemoteDownloadPolicyTests,DingtalkDocumentExportWorkerTests,DingtalkHttpClientTests test
```

Expected: 当前实现允许任意 HTTP(S) 地址或不限制响应大小而失败。

- [x] **Step 4: 实现允许列表和每跳校验**

新增配置：

```yaml
dingtalk:
  export:
    allowed-download-hosts: ${DINGTALK_ALLOWED_DOWNLOAD_HOSTS:}
    max-attachment-size-bytes: ${DINGTALK_MAX_ATTACHMENT_SIZE_BYTES:104857600}
```

默认空列表表示不下载普通外部链接。钉钉 API 返回的下载地址也必须匹配部署时配置的真实下载域名。重定向由代码手动跟随，最多 5 跳，每一跳重新校验。

- [x] **Step 5: 将凭证改为环境注入**

`application.yml` 只保留：

```yaml
app-key: ${DINGTALK_APP_KEY:}
app-secret: ${DINGTALK_APP_SECRET:}
operator-id: ${DINGTALK_OPERATOR_ID:}
```

在模块启动校验中拒绝空值。实际已经进入版本库的钉钉凭证由管理员在钉钉开放平台撤销并轮换；新值只进入部署密钥系统，不写入 Git。

- [x] **Step 6: 运行测试并提交**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=SafeRemoteDownloadPolicyTests,DingtalkDocumentExportWorkerTests,DingtalkHttpClientTests test
```

Expected: 全部通过。

复审补充验证：实际连接使用安全策略返回的 DNS 地址；响应头后中途停流会触发读取超时；超限后立即中断连接且不排空剩余响应体；网页域名、版本号路径和服务端页面后缀不会被误判为附件；非正数附件上限在启动时拒绝。

```powershell
git add src/main/resources/application.yml src/main/java/com/example/dataplatform/config/DingtalkExportProperties.java src/main/java/com/example/dataplatform/dingtalk src/test/java/com/example/dataplatform/dingtalk docs/dev/dingtalk-export-module.md
git commit -m "fix: secure dingtalk export credentials and downloads"
```

---

### Task 8: 增加交付包过期、清理和容量限制（已完成）

**Files:**
- Create: `src/main/java/com/example/dataplatform/config/DocumentDeliveryProperties.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/cleanup/DocumentDeliveryCleanupService.java`
- Create: `src/main/java/com/example/dataplatform/documentdelivery/cleanup/DocumentDeliveryCleanupScheduler.java`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/mapper/DocumentDeliveryJobMapper.java`
- Modify: `src/main/resources/mapper/DocumentDeliveryJobMapper.xml`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/service/impl/DocumentDeliveryServiceImpl.java`
- Modify: `src/main/java/com/example/dataplatform/documentdelivery/service/impl/ZipDocumentPackageService.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentCollector.java`
- Modify: `src/main/java/com/example/dataplatform/common/exception/ErrorCode.java`
- Create: `src/test/java/com/example/dataplatform/documentdelivery/cleanup/DocumentDeliveryCleanupServiceTests.java`
- Modify: `src/test/java/com/example/dataplatform/documentdelivery/service/impl/ZipDocumentPackageServiceTests.java`
- Modify: `src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentCollectorTests.java`

补充验收已完成：`DOCUMENT_DELIVERY_EXPIRED` 映射 HTTP 410，应用启用清理调度，且共享文档缓存不属于本任务的清理范围。

**Interfaces:**
- Consumes: 过期任务、ZIP 路径、staging 根目录、最大文档数和最大 ZIP 字节数。
- Produces: `int cleanupExpired(LocalDateTime now)`；`DOCUMENT_DELIVERY_LIMIT_EXCEEDED`。

- [x] **Step 1: 编写过期清理测试**

插入一个已过期成功任务和一个未过期任务，创建对应 ZIP，执行清理后断言：过期 ZIP 删除且状态变为 `EXPIRED`，未过期 ZIP 和共享文档缓存保持不变。

- [x] **Step 2: 编写容量限制测试**

文档收集超过 `maxDocumentsPerJob` 时失败；ZIP 写入超过 `maxPackageSizeBytes` 时删除 `.part` 并返回 `DOCUMENT_DELIVERY_LIMIT_EXCEEDED`。

- [x] **Step 3: 运行测试并确认失败**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=DocumentDeliveryCleanupServiceTests,ZipDocumentPackageServiceTests,DingtalkDocumentCollectorTests test
```

Expected: 清理服务和容量限制不存在而失败。

- [x] **Step 4: 实现配置和生命周期**

配置默认值严格采用 Spec：保留 24 小时、每 30 分钟清理、单任务最多 1000 篇、ZIP 最多 1 GiB、单附件最多 100 MiB。

任务成功时：

```java
job.setExpiresAt(job.getFinishedAt().plusHours(properties.getPackageRetentionHours()));
```

下载时先判断 `expiresAt`，过期返回 HTTP 410 和 `DOCUMENT_DELIVERY_EXPIRED`。

- [x] **Step 5: 实现定时清理**

mapper 查询 `expires_at <= now AND status = 'SUCCESS'`。清理服务验证 ZIP 位于交付包根目录后删除文件，再以条件更新把任务改为 `EXPIRED`。同时清理超过阈值的 `.part` 和 `.staging`，不得沿数据库中的任意路径递归删除。

- [x] **Step 6: 运行测试并提交**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=DocumentDeliveryCleanupServiceTests,DocumentDeliveryServiceImplTests,DocumentDeliveryControllerTests,ZipDocumentPackageServiceTests,DingtalkDocumentCollectorTests test
```

Expected: 全部通过。

```powershell
git add src/main/java/com/example/dataplatform/config/DocumentDeliveryProperties.java src/main/java/com/example/dataplatform/documentdelivery src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentCollector.java src/main/java/com/example/dataplatform/common/exception/ErrorCode.java src/main/resources/mapper/DocumentDeliveryJobMapper.xml src/test/java/com/example/dataplatform/documentdelivery src/test/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentCollectorTests.java
git commit -m "feat: manage document delivery lifecycle"
```

---

### Task 9: 完成端到端验证和中文文档（已完成）

**Files:**
- Modify: `docs/dev/document-delivery-module.md`
- Modify: `README.md`
- Modify: `src/test/java/com/example/dataplatform/dingtalk/controller/OpenApiDocumentationTests.java`
- Create: `src/test/java/com/example/dataplatform/documentdelivery/DocumentDeliveryIntegrationTests.java`

**Interfaces:**
- Consumes: 前八个任务形成的完整对外协议。
- Produces: 多客户端端到端回归测试、更新后的中文调用文档和 OpenAPI 契约。

- [x] **Step 1: 编写端到端测试**

使用 H2、临时文件目录和 stub 钉钉客户端覆盖：

```text
客户端 A 鉴权创建任务
  -> 相同幂等键重复请求返回同一 deliveryId
  -> 等待任务 SUCCESS
  -> 客户端 B 查询返回 404
  -> 客户端 A 下载 ZIP
  -> 校验 ZIP 无危险条目
  -> 推进时间并执行清理
  -> 下载返回 410
```

- [x] **Step 2: 运行端到端测试并修正契约差异**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -Dtest=DocumentDeliveryIntegrationTests,OpenApiDocumentationTests test
```

Expected: 全部通过。

- [x] **Step 3: 更新中文模块文档**

文档必须包含：三个接口的请求示例、三个必需请求头、`202` 轮询流程、刷新策略限制、错误码、任务归属、幂等规则、ZIP 保留时间和部署所需环境变量。删除把 `USE_CACHE` 描述为当前可用能力的内容。

- [x] **Step 4: 运行完整测试和打包**

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd test
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -DskipTests package
```

Expected: 测试结果 `Failures: 0, Errors: 0`，打包结果 `BUILD SUCCESS`。

- [x] **Step 5: 检查密钥和内部路径泄露**

Run:

```powershell
rg -n "app-key:\s+[^$]|app-secret:\s+[^$]|packagePath|exportJobId" src/main/resources src/main/java/com/example/dataplatform/documentdelivery/domain/vo docs/dev/document-delivery-module.md
```

Expected: 默认配置没有明文密钥；外部 VO 和调用文档不包含 `packagePath`、`exportJobId`。

- [x] **Step 6: 提交**

```powershell
git add docs/dev/document-delivery-module.md README.md src/test/java/com/example/dataplatform/documentdelivery/DocumentDeliveryIntegrationTests.java src/test/java/com/example/dataplatform/dingtalk/controller/OpenApiDocumentationTests.java
git commit -m "docs: finalize hardened document delivery workflow"
```

---

## 最终验收

- [x] `REFRESH_IF_STALE` 路径交付成功，ZIP 可下载且内容完整。
- [x] `USE_CACHE` 和 `FORCE_REFRESH` 返回明确不支持错误。
- [x] 两个客户端的任务、状态和下载资源完全隔离。
- [x] 重复请求不产生重复交付和钉钉导出任务。
- [x] 刷新失败保留上一版成功缓存。
- [x] 并发刷新不产生覆盖、回退或半成品 ZIP。
- [x] 重启、线程池拒绝和超时后不存在永久非终态任务。
- [x] ZIP 路径、外部链接、附件大小和磁盘容量边界均有自动化测试。
- [x] ZIP 到期后删除并返回 410，共享缓存不被误删。
- [x] 默认配置不包含钉钉明文凭证。
- [ ] 旧凭证已在钉钉侧轮换（需要钉钉开放平台或密钥管理系统的外部证据）。
- [x] 完整测试和 Maven 打包通过。

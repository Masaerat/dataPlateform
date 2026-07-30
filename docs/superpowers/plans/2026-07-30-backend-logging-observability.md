# 后端日志可观测性实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为项目建立可复用的后端日志落地方式，并先在钉钉 Markdown 导出关键链路中实现可排查、低噪声、可按需开启 DEBUG 的控制台日志。

**Architecture:** 使用项目已有 Lombok `@Slf4j` 和 Spring Boot Logback 控制台日志能力。默认 `INFO` 输出任务生命周期和最终统计，详细诊断放到 `DEBUG`，失败和重试按 `WARN/ERROR` 分层记录。日志增强不改变接口返回、导出流程、重试策略和数据库状态流转。

**Tech Stack:** Java 17、Spring Boot、Lombok `@Slf4j`、Logback、Maven、JUnit 5、Mockito。

## Global Constraints

- spec 和 plan 必须使用中文。
- 不给每个 Mapper 调用都加日志。
- 不默认开启 MyBatis SQL 日志。
- 不打印密钥、访问令牌、完整下载地址或钉钉应用凭证。
- 不改变导出行为、重试行为或接口返回结构。
- 默认 `com.example.dataplatform` 为 `INFO`。
- `com.example.dataplatform.dingtalk` 支持通过环境变量切换到 `DEBUG`。
- 最终失败点保留异常堆栈；重试过程使用简洁 `WARN`，避免重复堆栈刷屏。

---

## 文件结构

- Modify: `src/main/resources/application.yml`
  - 增加控制台日志格式和包级别配置。
- Modify: `src/main/java/com/example/dataplatform/dingtalk/controller/DingtalkMarkdownExportController.java`
  - 记录接口入口日志和任务查询 DEBUG 日志。
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkMarkdownExportServiceImpl.java`
  - 记录任务创建、开始、收集、计划、批量落库、收尾、失败、同步状态更新日志。
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentTaskScheduler.java`
  - 记录文档调度开始、单文档进入运行、调度完成、超时或异常失败日志。
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentExportWorker.java`
  - 记录单文档导出尝试、重试、成功、最终失败、引用文档和附件降级、轮询失败和超时日志。
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentCollector.java`
  - 记录收集开始/完成、分页和目录递归 DEBUG 日志。
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkWikiPathResolver.java`
  - 记录路径解析、工作区命中、目录命中和未找到 WARN 日志。
- Modify: `src/main/java/com/example/dataplatform/dingtalk/client/DingtalkHttpClient.java`
  - 记录钉钉 API 调用摘要、下载摘要、失败日志，并保证不打印 token、secret 和完整下载 URL。
- Test: `src/test/java/com/example/dataplatform/dingtalk/client/DingtalkHttpClientTests.java`
  - 如果加入安全摘要辅助方法，则增加测试验证不会返回完整 URL 查询参数。
- Test: existing Maven suite
  - 运行 `mvn test`，确保日志改动不破坏现有行为。

---

### Task 1: 日志配置

**Files:**
- Modify: `src/main/resources/application.yml`

**Interfaces:**
- Consumes: Spring Boot logging configuration keys.
- Produces: 环境变量 `APP_LOG_LEVEL`、`DINGTALK_LOG_LEVEL`、`LOG_CONSOLE_PATTERN` 可控制日志级别和控制台格式。

- [ ] **Step 1: 打开配置文件**

读取当前配置，确认 `application.yml` 还没有 `logging` 节点：

```powershell
Get-Content -Raw -Encoding UTF8 src\main\resources\application.yml
```

- [ ] **Step 2: 增加 logging 配置**

在 `springdoc` 配置块后、`dingtalk` 配置块前增加：

```yaml
logging:
  level:
    root: ${ROOT_LOG_LEVEL:INFO}
    com.example.dataplatform: ${APP_LOG_LEVEL:INFO}
    com.example.dataplatform.dingtalk: ${DINGTALK_LOG_LEVEL:${APP_LOG_LEVEL:INFO}}
  pattern:
    console: ${LOG_CONSOLE_PATTERN:%d{yyyy-MM-dd HH:mm:ss.SSS} %-5level [%thread] %logger{36} - %msg%n}
```

注意保持 YAML 缩进为两个空格。

- [ ] **Step 3: 校验配置语法**

运行：

```powershell
mvn -q -DskipTests compile
```

Expected: 编译成功，Spring 配置资源不报 YAML 解析错误。

- [ ] **Step 4: 提交配置改动**

```powershell
git add src/main/resources/application.yml
git commit -m "chore: configure application console logging"
```

---

### Task 2: 接口入口和任务编排日志

**Files:**
- Modify: `src/main/java/com/example/dataplatform/dingtalk/controller/DingtalkMarkdownExportController.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkMarkdownExportServiceImpl.java`

**Interfaces:**
- Consumes: existing `DingtalkMarkdownExportService.create(DingtalkMarkdownExportCreateRequest request)` and `get(String jobId)` behavior.
- Produces: job-level logs with `jobId`、`wikiPath`、`workspaceName`、`includeSubfolders`、`outputDirectory`、document counts.

- [ ] **Step 1: 给 Controller 增加 `@Slf4j`**

在 `DingtalkMarkdownExportController.java` 增加 import：

```java
import lombok.extern.slf4j.Slf4j;
```

在类上增加注解：

```java
@Slf4j
@RestController
@RequestMapping("/api/dingtalk/markdown-exports")
public class DingtalkMarkdownExportController {
```

- [ ] **Step 2: 给 Controller 增加入口日志**

修改 `create` 和 `get`：

```java
@PostMapping
public DingtalkMarkdownExportCreateResponse create(@Valid @RequestBody DingtalkMarkdownExportCreateRequest request) {
    log.info("Received DingTalk markdown export create request, wikiPath={}, includeSubfolders={}, outputDirectory={}",
            request.getWikiPath(), request.getIncludeSubfolders(), request.getOutputDirectory());
    return exportService.create(request);
}

@GetMapping("/{jobId}")
public DingtalkMarkdownExportJobResponse get(@PathVariable String jobId) {
    log.debug("Received DingTalk markdown export query request, jobId={}", jobId);
    return exportService.get(jobId);
}
```

- [ ] **Step 3: 给 Service 增加 `@Slf4j`**

在 `DingtalkMarkdownExportServiceImpl.java` 增加 import：

```java
import lombok.extern.slf4j.Slf4j;
```

在类上增加注解：

```java
@Slf4j
@Service
public class DingtalkMarkdownExportServiceImpl implements DingtalkMarkdownExportService {
```

- [ ] **Step 4: 在创建任务后记录 INFO 日志**

在 `jobMapper.insert(job);` 之后增加：

```java
log.info("Created DingTalk markdown export job, jobId={}, wikiPath={}, workspaceName={}, includeSubfolders={}, outputDirectory={}",
        jobId, request.getWikiPath(), parsed.workspaceName(), job.getIncludeSubfolders(), outputRoot);
```

- [ ] **Step 5: 在查询任务时记录 DEBUG 日志**

在 `get(String jobId)` 找到 job 后增加：

```java
log.debug("Loaded DingTalk markdown export job, jobId={}, status={}, totalDocs={}, exportedDocs={}, failedDocs={}, pendingDocs={}, runningDocs={}",
        job.getJobId(), job.getStatus(), job.getTotalDocs(), job.getExportedDocs(), job.getFailedDocs(),
        job.getPendingDocs(), job.getRunningDocs());
```

- [ ] **Step 6: 在 `runJob` 中记录任务生命周期**

在任务设置为 `RUNNING` 并更新数据库后增加：

```java
log.info("Started DingTalk markdown export job, jobId={}, wikiPath={}, workspaceName={}, outputDirectory={}",
        job.getJobId(), job.getWikiPath(), job.getWorkspaceName(), job.getOutputDirectory());
```

在路径解析后增加：

```java
log.debug("Parsed DingTalk wiki path for export job, jobId={}, workspaceName={}, folderPath={}",
        jobId, parsed.workspaceName(), parsed.folderPath());
```

在 `documentCollector.collect(job.getOperatorId(), folder, job.getIncludeSubfolders())` 后增加：

```java
log.info("Collected DingTalk documents for export job, jobId={}, documentCount={}, includeSubfolders={}",
        jobId, collected.size(), job.getIncludeSubfolders());
```

在 `incrementalPlanner.createPlan(job.getWorkspaceName(), collected)` 后增加：

```java
long pendingCount = plan.stream()
        .filter(documentPlan -> documentPlan.status() == DingtalkExportDocumentStatus.PENDING)
        .count();
long skippedCount = plan.size() - pendingCount;
log.info("Created DingTalk export plan, jobId={}, totalDocuments={}, pendingDocuments={}, skippedDocuments={}",
        jobId, plan.size(), pendingCount, skippedCount);
```

- [ ] **Step 7: 记录批量落库和同步状态 DEBUG 日志**

在 `insertDocumentsInBatches` 循环内增加：

```java
log.debug("Inserted DingTalk export document batch, jobId={}, batchStart={}, batchEnd={}, batchSize={}",
        documents.get(start).getJobId(), start, end, end - start);
```

在 `updateSyncStateForSuccessfulDocuments` 中增加计数：

```java
int upserted = 0;
for (DingtalkExportDocument document : documentMapper.findByJobId(job.getJobId())) {
    if (document.getStatus() != DingtalkExportDocumentStatus.SUCCESS) {
        continue;
    }
    // existing state construction and upsert
    syncStateMapper.upsert(state);
    upserted++;
}
log.debug("Updated DingTalk document sync states, jobId={}, upsertedCount={}", job.getJobId(), upserted);
```

- [ ] **Step 8: 记录任务完成和失败**

在 `finishJob` 的 `jobMapper.updateStatusAndCounts(job);` 后增加：

```java
log.info("Finished DingTalk markdown export job, jobId={}, status={}, totalDocs={}, exportedDocs={}, failedDocs={}",
        job.getJobId(), job.getStatus(), job.getTotalDocs(), job.getExportedDocs(), job.getFailedDocs());
```

在 `runJob` 的 `catch` 块里，状态更新后增加：

```java
log.error("Failed DingTalk markdown export job, jobId={}, wikiPath={}, message={}",
        jobId, job == null ? null : job.getWikiPath(), exception.getMessage(), exception);
```

如果实现者发现 `job` 理论上不会为 null，也保留 null 防御，因为异常可能发生在查询后续逻辑中。

- [ ] **Step 9: 运行编译**

```powershell
mvn -q -DskipTests compile
```

Expected: 编译成功。

- [ ] **Step 10: 提交任务编排日志**

```powershell
git add src/main/java/com/example/dataplatform/dingtalk/controller/DingtalkMarkdownExportController.java src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkMarkdownExportServiceImpl.java
git commit -m "feat: log dingtalk export job lifecycle"
```

---

### Task 3: 文档调度日志

**Files:**
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentTaskScheduler.java`

**Interfaces:**
- Consumes: existing `process(String operatorId, String jobId, Path jobOutputRoot)`.
- Produces: scheduler-level logs for pending document count、document start、timeout/failure、scheduler completion.

- [ ] **Step 1: 增加 `@Slf4j`**

增加 import：

```java
import lombok.extern.slf4j.Slf4j;
```

在类上增加：

```java
@Slf4j
@Service
public class DingtalkDocumentTaskScheduler {
```

- [ ] **Step 2: 记录调度开始**

在查询 `pendingDocuments` 后增加：

```java
log.info("Scheduling DingTalk export documents, jobId={}, pendingDocuments={}, outputRoot={}",
        jobId, pendingDocuments.size(), jobOutputRoot);
```

- [ ] **Step 3: 记录单文档进入 RUNNING**

在 `documentMapper.updateProgress(document);` 后增加：

```java
log.debug("Started DingTalk document export task, jobId={}, dentryUuid={}, docName={}",
        jobId, document.getDentryUuid(), document.getDocName());
```

- [ ] **Step 4: 记录终态更新**

在成功写入 `result` 后增加：

```java
log.debug("Updated DingTalk document export result, jobId={}, dentryUuid={}, docName={}, status={}",
        jobId, result.getDentryUuid(), result.getDocName(), result.getStatus());
```

- [ ] **Step 5: 记录调度完成**

在 `CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();` 后增加：

```java
log.info("Completed DingTalk document scheduling, jobId={}, scheduledDocuments={}",
        jobId, pendingDocuments.size());
```

- [ ] **Step 6: 记录超时或异常失败**

在 `markFailed` 中 `progressService.refreshCounts(jobId);` 后增加：

```java
Throwable cause = unwrap(exception);
if (cause instanceof TimeoutException) {
    log.warn("DingTalk document export timed out, jobId={}, dentryUuid={}, docName={}, timeoutSeconds={}",
            jobId, document.getDentryUuid(), document.getDocName(), documentTimeout.toSeconds());
} else {
    log.error("DingTalk document export task failed before worker result, jobId={}, dentryUuid={}, docName={}, message={}",
            jobId, document.getDentryUuid(), document.getDocName(), cause.getMessage(), cause);
}
```

- [ ] **Step 7: 运行相关测试**

```powershell
mvn -q -Dtest=DingtalkDocumentTaskSchedulerTests test
```

Expected: 测试通过。

- [ ] **Step 8: 提交文档调度日志**

```powershell
git add src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentTaskScheduler.java
git commit -m "feat: log dingtalk document scheduling"
```

---

### Task 4: 单文档导出 Worker 日志

**Files:**
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentExportWorker.java`

**Interfaces:**
- Consumes: existing `exportDocument(String operatorId, DingtalkExportDocument document, Path jobOutputRoot)`.
- Produces: document-level logs for attempts、retry、success、final failure、fallback、poll timeout/failure.

- [ ] **Step 1: 增加 `@Slf4j`**

增加 import：

```java
import lombok.extern.slf4j.Slf4j;
```

在类上增加：

```java
@Slf4j
@Service
public class DingtalkDocumentExportWorker {
```

- [ ] **Step 2: 记录单文档导出开始和每次尝试**

在 `exportDocument` 设置初始状态后增加：

```java
log.info("Started DingTalk document export, jobId={}, dentryUuid={}, docName={}, maxRetryCount={}",
        document.getJobId(), document.getDentryUuid(), document.getDocName(), maxRetryCount);
```

在 `for` 循环进入 `try` 前增加：

```java
log.debug("Attempting DingTalk document export, jobId={}, dentryUuid={}, docName={}, attempt={}",
        document.getJobId(), document.getDentryUuid(), document.getDocName(), attempt + 1);
```

- [ ] **Step 3: 记录可重试失败**

在 `if (attempt < maxRetryCount && isRetryable(exception))` 分支内、`sleepBeforeRetry(attempt);` 前增加：

```java
Duration delay = retryDelay(attempt);
log.warn("Retrying DingTalk document export, jobId={}, dentryUuid={}, docName={}, attempt={}, nextDelayMs={}, errorType={}, message={}",
        document.getJobId(), document.getDentryUuid(), document.getDocName(), attempt + 1, delay.toMillis(),
        exception.getClass().getSimpleName(), exception.getMessage());
sleepBeforeRetry(delay);
```

实现时把原来的 `sleepBeforeRetry(attempt);` 替换成 `sleepBeforeRetry(delay);`，避免重复计算。

同时把原方法：

```java
private void sleepBeforeRetry(int attempt) {
    Duration delay = retryDelay(attempt);
    if (delay.isZero()) {
        return;
    }
    try {
        Thread.sleep(delay.toMillis());
    } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
    }
}
```

改为：

```java
private void sleepBeforeRetry(Duration delay) {
    if (delay.isZero()) {
        return;
    }
    try {
        Thread.sleep(delay.toMillis());
    } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
    }
}
```

- [ ] **Step 4: 记录最终失败**

在最终失败字段设置完成后、`return document;` 前增加：

```java
log.error("Failed DingTalk document export after retries, jobId={}, dentryUuid={}, docName={}, retryCount={}, errorCode={}, message={}",
        document.getJobId(), document.getDentryUuid(), document.getDocName(), document.getRetryCount(),
        document.getErrorCode(), document.getErrorMessage(), exception);
```

- [ ] **Step 5: 记录导出成功**

在 `exportDocumentAttempt` 设置 `SUCCESS` 后增加：

```java
log.info("Finished DingTalk document export, jobId={}, dentryUuid={}, docName={}, localPath={}",
        document.getJobId(), document.getDentryUuid(), document.getDocName(), document.getLocalPath());
```

- [ ] **Step 6: 记录直接附件和降级附件**

在 `directAttachmentFormat != null` 分支返回前增加：

```java
log.info("Exporting DingTalk document as direct attachment, dentryUuid={}, docName={}, targetFormat={}",
        dentryUuid, docName, directAttachmentFormat);
```

在 `exportTopLevelAttachmentFromHint` 中 `targetFormat == null` 判断后、返回附件前增加：

```java
log.warn("Falling back to DingTalk top-level attachment export, dentryUuid={}, docName={}, targetFormat={}, sourceMessage={}",
        dentryUuid, docName, targetFormat, sourceException.getMessage());
```

在 `localizeReferencedDocuments` 中引用文档导出失败的 catch 内，现有 `warnings.add("Referenced document export failed, trying attachment download: " + label + " (" + exception.getMessage() + ")");` 后增加：

```java
log.warn("Referenced DingTalk document export failed, label={}, dentryUuid={}, message={}",
        label, dentryUuid, exception.getMessage());
```

在附件下载失败 catch 内，现有 `warnings.add("Attachment download failed: " + label + " (" + exception.getMessage() + ")");` 后增加：

```java
log.warn("DingTalk attachment download failed, label={}, hrefHost={}, message={}",
        label, safeHost(href), exception.getMessage());
```

同时新增私有方法：

```java
private String safeHost(String href) {
    try {
        URI uri = URI.create(href);
        return uri.getHost();
    } catch (Exception exception) {
        return "invalid-uri";
    }
}
```

这个方法只返回 host，不打印完整 URL。

- [ ] **Step 7: 记录远端导出轮询失败和超时**

在 `waitForDownloadUrl` 中 `result.isFailed()` 分支抛异常前增加：

```java
log.warn("DingTalk export task failed, taskId={}, message={}", taskId, result.errorMessage());
```

在超时抛异常前增加：

```java
log.warn("DingTalk export task polling timed out, taskId={}, timeoutSeconds={}",
        taskId, pollTimeout.toSeconds());
```

- [ ] **Step 8: 运行 Worker 测试**

```powershell
mvn -q -Dtest=DingtalkDocumentExportWorkerTests,DingtalkDocumentExportWorkerBeanTests test
```

Expected: 测试通过。

- [ ] **Step 9: 提交 Worker 日志**

```powershell
git add src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentExportWorker.java
git commit -m "feat: log dingtalk document export worker"
```

---

### Task 5: 路径解析和文档收集日志

**Files:**
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentCollector.java`
- Modify: `src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkWikiPathResolver.java`

**Interfaces:**
- Consumes: existing `collect(String operatorId, ResolvedWikiFolder folder, boolean includeSubfolders)` and `resolve(String operatorId, ParsedWikiPath parsed)`.
- Produces: DEBUG logs for pagination/path resolution and WARN logs before not-found exceptions.

- [ ] **Step 1: 给两个类增加 `@Slf4j`**

两个文件都增加：

```java
import lombok.extern.slf4j.Slf4j;
```

并在 `@Service` 上方增加：

```java
@Slf4j
```

- [ ] **Step 2: 给 Collector 增加收集开始和完成日志**

在 `collect` 方法开始增加：

```java
log.debug("Collecting DingTalk documents, rootNodeId={}, folderPath={}, includeSubfolders={}",
        folder.nodeId(), folder.folderPath(), includeSubfolders);
```

在 `return documents;` 前增加：

```java
log.info("Collected DingTalk documents, rootNodeId={}, documentCount={}, includeSubfolders={}",
        folder.nodeId(), documents.size(), includeSubfolders);
```

- [ ] **Step 3: 给 Collector 增加分页和递归 DEBUG 日志**

在 `collectUnder` 每次 `listNodes` 后增加：

```java
log.debug("Listed DingTalk nodes, parentNodeId={}, currentPath={}, itemCount={}, hasNextPage={}",
        parentNodeId, currentPath, page.items().size(), page.nextToken() != null && !page.nextToken().isBlank());
```

在 `node.isFile()` 分支添加文档后增加：

```java
log.debug("Collected DingTalk file node, nodeId={}, name={}, sourcePath={}",
        node.nodeId(), node.name(), nodePath);
```

在递归文件夹前增加：

```java
log.debug("Descending into DingTalk folder node, nodeId={}, name={}, sourcePath={}",
        node.nodeId(), node.name(), nodePath);
```

- [ ] **Step 4: 给 Resolver 增加路径解析日志**

在 `resolve` 开始增加：

```java
log.debug("Resolving DingTalk wiki path, workspaceName={}, folderPath={}",
        parsed.workspaceName(), parsed.folderPath());
```

在返回前增加：

```java
log.debug("Resolved DingTalk wiki path, workspaceName={}, folderPath={}, nodeId={}",
        workspace.name(), parsed.folderPath(), currentNodeId);
```

- [ ] **Step 5: 给 Resolver 增加命中和未找到日志**

在 `findWorkspace` 命中前增加：

```java
log.debug("Matched DingTalk workspace, workspaceName={}, workspaceId={}, rootNodeId={}",
        workspace.name(), workspace.workspaceId(), workspace.rootNodeId());
```

在抛 `DINGTALK_WORKSPACE_NOT_FOUND` 前增加：

```java
log.warn("DingTalk workspace not found, workspaceName={}", workspaceName);
```

在 `findChildFolder` 命中前增加：

```java
log.debug("Matched DingTalk folder node, parentNodeId={}, segment={}, nodeId={}",
        parentNodeId, segment, node.nodeId());
```

在抛 `DINGTALK_NODE_NOT_FOUND` 前增加：

```java
log.warn("DingTalk folder node not found, parentNodeId={}, segment={}", parentNodeId, segment);
```

- [ ] **Step 6: 运行相关测试**

```powershell
mvn -q -Dtest=DingtalkDocumentCollectorTests,DingtalkWikiPathResolverTests test
```

Expected: 测试通过。

- [ ] **Step 7: 提交路径和收集日志**

```powershell
git add src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkDocumentCollector.java src/main/java/com/example/dataplatform/dingtalk/service/impl/DingtalkWikiPathResolver.java
git commit -m "feat: log dingtalk path resolution and collection"
```

---

### Task 6: 钉钉 HTTP 客户端日志和安全摘要

**Files:**
- Modify: `src/main/java/com/example/dataplatform/dingtalk/client/DingtalkHttpClient.java`
- Test: `src/test/java/com/example/dataplatform/dingtalk/client/DingtalkHttpClientTests.java`

**Interfaces:**
- Consumes: existing private `get(String uri)`、`post(String uri, Map<String, Object> body)`、`downloadFile(String downloadUrl, Path targetFile)`.
- Produces: 安全操作日志和包可见辅助方法 `safeApiName(String uri)`、`safeDownloadHost(String downloadUrl)`。

- [ ] **Step 1: 增加 `@Slf4j`**

增加 import：

```java
import lombok.extern.slf4j.Slf4j;
```

在类上增加：

```java
@Slf4j
@Component
public class DingtalkHttpClient implements DingtalkClient {
```

- [ ] **Step 2: 新增安全摘要方法**

在 `DingtalkHttpClient` 方法区增加包可见方法，方便单元测试直接验证安全摘要结果：

```java
String safeApiName(String uri) {
    if (uri == null || uri.isBlank()) {
        return "unknown";
    }
    int queryIndex = uri.indexOf('?');
    return queryIndex >= 0 ? uri.substring(0, queryIndex) : uri;
}

String safeDownloadHost(String downloadUrl) {
    try {
        return URI.create(downloadUrl).getHost();
    } catch (Exception exception) {
        return "invalid-url";
    }
}
```

这两个方法不返回 query 参数，因此不会打印 `operatorId`、`nextToken`、临时下载签名等内容。

- [ ] **Step 3: 给 token 获取增加 DEBUG 日志，不打印 token**

在 `accessToken()` 缓存命中时增加：

```java
log.debug("Using cached DingTalk access token, expiresAt={}", tokenExpiresAt);
```

在获取新 token 成功后增加：

```java
log.debug("Refreshed DingTalk access token, expiresAt={}", tokenExpiresAt);
```

不要打印 `cachedAccessToken`。

- [ ] **Step 4: 给 GET/POST 增加摘要日志**

把 `get` 方法改成：

```java
private Map<String, Object> get(String uri) {
    String api = safeApiName(uri);
    try {
        log.debug("Calling DingTalk API, method=GET, api={}", api);
        Map<String, Object> response = restClient.get()
                .uri(uri)
                .header("x-acs-dingtalk-access-token", accessToken())
                .retrieve()
                .body(Map.class);
        log.debug("DingTalk API call completed, method=GET, api={}, hasResponse={}", api, response != null);
        return response;
    } catch (Exception exception) {
        log.error("DingTalk API call failed, method=GET, api={}, message={}", api, exception.getMessage(), exception);
        throw exception;
    }
}
```

把 `post` 方法改成：

```java
private Map<String, Object> post(String uri, Map<String, Object> body) {
    String api = safeApiName(uri);
    try {
        log.debug("Calling DingTalk API, method=POST, api={}", api);
        Map<String, Object> response = restClient.post()
                .uri(uri)
                .header("x-acs-dingtalk-access-token", accessToken())
                .body(body)
                .retrieve()
                .body(Map.class);
        log.debug("DingTalk API call completed, method=POST, api={}, hasResponse={}", api, response != null);
        return response;
    } catch (Exception exception) {
        log.error("DingTalk API call failed, method=POST, api={}, message={}", api, exception.getMessage(), exception);
        throw exception;
    }
}
```

`body` 不能打印，因为 token 接口 body 包含 `appSecret`。

- [ ] **Step 5: 给下载增加安全日志**

在 `downloadFile` try 块开始增加：

```java
log.debug("Downloading DingTalk export file, host={}, targetFile={}",
        safeDownloadHost(downloadUrl), targetFile);
```

在写文件后增加：

```java
log.debug("Downloaded DingTalk export file, host={}, targetFile={}, bytes={}",
        safeDownloadHost(downloadUrl), targetFile, bytes == null ? 0 : bytes.length);
```

在 catch 中抛异常前增加：

```java
log.error("Failed to download DingTalk export file, host={}, targetFile={}, message={}",
        safeDownloadHost(downloadUrl), targetFile, exception.getMessage(), exception);
```

仍然抛出原有 `BusinessException`：

```java
throw new BusinessException(ErrorCode.DINGTALK_DOWNLOAD_FAILED, "Failed to download DingTalk export file: " + exception.getMessage());
```

- [ ] **Step 6: 确认安全摘要方法不是 public**

确认 `safeApiName` 和 `safeDownloadHost` 是包可见方法：

```java
String safeApiName(String uri) {
    if (uri == null || uri.isBlank()) {
        return "unknown";
    }
    int queryIndex = uri.indexOf('?');
    return queryIndex >= 0 ? uri.substring(0, queryIndex) : uri;
}

String safeDownloadHost(String downloadUrl) {
    try {
        return URI.create(downloadUrl).getHost();
    } catch (Exception exception) {
        return "invalid-url";
    }
}
```

不要把这两个方法设为 `public`，它们不是业务接口。

- [ ] **Step 7: 增加安全摘要测试**

在 `DingtalkHttpClientTests.java` 增加测试：

```java
@Test
void safeApiNameRemovesQueryString() {
    DingtalkHttpClient client = new DingtalkHttpClient(properties());

    assertThat(client.safeApiName("/v2.0/wiki/nodes?operatorId=user&nextToken=secret"))
            .isEqualTo("/v2.0/wiki/nodes");
}

@Test
void safeDownloadHostReturnsOnlyHost() {
    DingtalkHttpClient client = new DingtalkHttpClient(properties());

    assertThat(client.safeDownloadHost("https://example.dingtalk.com/file?signature=secret"))
            .isEqualTo("example.dingtalk.com");
}
```

如果文件中没有 `properties()` helper，则新增：

```java
private DingtalkExportProperties properties() {
    DingtalkExportProperties properties = new DingtalkExportProperties();
    properties.setAppKey("app-key");
    properties.setAppSecret("app-secret");
    properties.setHttpConnectTimeoutSeconds(1);
    properties.setHttpReadTimeoutSeconds(1);
    return properties;
}
```

- [ ] **Step 8: 运行客户端测试**

```powershell
mvn -q -Dtest=DingtalkHttpClientTests test
```

Expected: 测试通过。

- [ ] **Step 9: 提交 HTTP 客户端日志**

```powershell
git add src/main/java/com/example/dataplatform/dingtalk/client/DingtalkHttpClient.java src/test/java/com/example/dataplatform/dingtalk/client/DingtalkHttpClientTests.java
git commit -m "feat: log dingtalk http client safely"
```

---

### Task 7: 全量验证和文档收尾

**Files:**
- Modify: `docs/dev/dingtalk-export-module.md` only if implementation adds user-visible logging configuration notes.

**Interfaces:**
- Consumes: all previous task commits.
- Produces: verified implementation and optional docs note for enabling DEBUG logs.

- [ ] **Step 1: 检查工作区状态**

```powershell
git status --short
```

Expected: 只看到本任务正在处理的文件。如果看到 `docs/dev/dingtalk-export-module.md` 已有未提交变更，不要覆盖，也不要自动提交，先确认 diff 属于谁。

- [ ] **Step 2: 运行全量测试**

```powershell
mvn test
```

Expected: 全部测试通过。

- [ ] **Step 3: 编译并检查日志相关文件**

```powershell
mvn -q -DskipTests compile
```

Expected: 编译成功。

```powershell
rg "appSecret|accessToken|downloadUrl|Authorization|x-acs-dingtalk-access-token" src/main/java/com/example/dataplatform
```

Expected: 这些字段可以出现在代码中用于请求或变量名，但新增日志语句里不能直接打印 `appSecret`、`accessToken`、完整 `downloadUrl` 或鉴权 header 值。

- [ ] **Step 4: 如需补充使用说明，追加中文文档**

如果 `docs/dev/dingtalk-export-module.md` 没有用户未提交变更，可以追加：

````markdown
## 日志排查

默认控制台会输出钉钉导出任务的关键生命周期日志。需要查看更详细的路径解析、分页、批次、轮询和下载诊断信息时，可以把 `DINGTALK_LOG_LEVEL` 设置为 `DEBUG` 后重新启动应用。

```powershell
$env:DINGTALK_LOG_LEVEL="DEBUG"
mvn spring-boot:run
```

日志中不会打印 `app-secret`、access token 和完整下载 URL。
````

如果该文件已有用户未提交修改，跳过这个文档追加，只在最终回复中说明没有动它。

- [ ] **Step 5: 最终提交**

如果 Step 4 追加了文档：

```powershell
git add docs/dev/dingtalk-export-module.md
git commit -m "docs: document dingtalk logging controls"
```

如果没有追加文档，不创建空提交。

- [ ] **Step 6: 汇总验证结果**

记录以下结果用于最终回复：

```text
mvn test: PASS
mvn -q -DskipTests compile: PASS
敏感信息日志检查: PASS
```

如果任何命令失败，先使用 `superpowers:systematic-debugging` 排查，不要声称完成。

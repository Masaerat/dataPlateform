# 后端日志可观测性说明

## 文档目的

这份文档给开发和排障人员使用，说明项目后端日志应该怎么打、怎么打开详细日志，以及当前钉钉导出模块已经记录了哪些关键链路。

日志的目标不是把每一行执行过程都打印出来，而是在出错时能快速回答：

- 哪个业务操作开始了？
- 处理到了哪个关键阶段？
- 哪个任务、文档或外部接口出了问题？
- 是可重试、可降级，还是已经最终失败？
- 有没有足够的业务 ID 可以继续查数据库或搜索日志？

## 日志配置

日志配置在 `src/main/resources/application.yml`：

```yaml
logging:
  level:
    root: ${ROOT_LOG_LEVEL:INFO}
    com.example.dataplatform: ${APP_LOG_LEVEL:INFO}
    com.example.dataplatform.dingtalk: ${DINGTALK_LOG_LEVEL:${APP_LOG_LEVEL:INFO}}
  pattern:
    console: ${LOG_CONSOLE_PATTERN:%d{yyyy-MM-dd HH:mm:ss.SSS} %-5level [%thread] %logger{36} - %msg%n}
```

默认情况下，项目日志级别是 `INFO`。这会输出关键业务生命周期日志，例如任务创建、任务开始、任务完成、任务失败、重试和超时。

需要排查钉钉导出细节时，可以临时打开钉钉模块的 `DEBUG` 日志：

```powershell
$env:DINGTALK_LOG_LEVEL="DEBUG"
mvn spring-boot:run
```

如果本机没有把 Maven 加入 `PATH`，可以使用本机 Maven 绝对路径或自行配置环境变量。

## 日志级别约定

`INFO` 用于默认可见的关键生命周期：

- 接口收到重要业务请求。
- 任务创建成功。
- 异步任务或批处理开始。
- 任务完成，并输出核心统计。

`WARN` 用于可恢复、可重试或可降级的问题：

- 文档导出发生可重试失败。
- 外部依赖短暂异常。
- 进入兜底逻辑。
- 超时任务被标记失败。

`ERROR` 用于业务已经失败或需要关注的问题：

- 任务级非预期异常。
- 单个对象重试耗尽后仍失败。
- 外部接口响应无法解析，导致当前业务无法继续。

`DEBUG` 用于默认关闭的深度排查信息：

- 路径解析结果。
- 分页、批次、筛选结果。
- 每次导出尝试、轮询、下载的非敏感摘要。
- 同步状态更新数量。

项目暂不使用 `TRACE` 作为常规日志级别。

## 敏感信息规则

日志里禁止打印：

- `appSecret`、密码、密钥。
- access token、refresh token、session、cookie。
- Authorization、签名、鉴权 header。
- 完整下载 URL，尤其是带签名参数的临时下载地址。
- 大段文档正文、文件内容、接口原始响应体。

钉钉 HTTP 客户端已经做了两类安全处理：

- API 日志只记录接口 path，不记录 query 参数。
- 下载日志只记录下载地址的 host，不记录完整 URL。
- HTTP 异常消息中的 URL 会脱敏为 `<redacted-url>`。

## 钉钉导出模块日志

当前日志覆盖这些类：

- `DingtalkMarkdownExportController`
- `DingtalkMarkdownExportServiceImpl`
- `DingtalkDocumentTaskScheduler`
- `DingtalkDocumentExportWorker`
- `DingtalkDocumentCollector`
- `DingtalkWikiPathResolver`
- `DingtalkHttpClient`

### 任务级日志

任务级日志用于定位一次导出任务的主线。

常见字段：

- `jobId`
- `wikiPath`
- `workspaceName`
- `includeSubfolders`
- `outputDirectory`
- `totalDocs`
- `exportedDocs`
- `failedDocs`
- `pendingDocuments`
- `skippedDocuments`

典型日志：

```text
Created DingTalk markdown export job, jobId=..., wikiPath=..., workspaceName=..., includeSubfolders=..., outputDirectory=...
Started DingTalk markdown export job, jobId=..., wikiPath=..., workspaceName=..., outputDirectory=...
Collected DingTalk documents for export job, jobId=..., documentCount=..., includeSubfolders=...
Created DingTalk export plan, jobId=..., totalDocuments=..., pendingDocuments=..., skippedDocuments=...
Finished DingTalk markdown export job, jobId=..., status=..., totalDocs=..., exportedDocs=..., failedDocs=...
```

排查时先搜索 `jobId`，通常可以串起这次任务从创建到完成的完整链路。

### 调度级日志

调度级日志用于定位文档任务是否被提交、是否超时、是否完成调度。

典型日志：

```text
Scheduling DingTalk export documents, jobId=..., pendingDocuments=..., outputRoot=...
DingTalk document export timed out, jobId=..., dentryUuid=..., docName=..., timeoutSeconds=...
Completed DingTalk document scheduling, jobId=..., scheduledDocuments=...
```

如果任务一直没有结束，优先看是否出现文档超时日志，以及数据库中该 `jobId` 下是否仍有 `PENDING` 或 `RUNNING` 文档。

### 文档级日志

文档级日志默认只输出重试、降级、最终失败等关键事件。单文档正常开始、成功、直接附件导出等细节放在 `DEBUG`。

常见字段：

- `jobId`
- `dentryUuid`
- `docName`
- `attempt`
- `retryCount`
- `errorCode`
- `message`

典型日志：

```text
Retrying DingTalk document export, jobId=..., dentryUuid=..., docName=..., attempt=..., nextDelayMs=..., errorType=..., message=...
Referenced DingTalk document export failed, label=..., dentryUuid=..., message=...
DingTalk export task failed, taskId=..., message=...
DingTalk export task polling timed out, taskId=..., timeoutSeconds=...
Failed DingTalk document export after retries, jobId=..., dentryUuid=..., docName=..., retryCount=..., errorCode=..., message=...
```

最终失败日志会保留异常堆栈，方便定位根因。重试日志只打印简洁信息，避免控制台被重复堆栈刷屏。

### 路径解析和文档收集日志

路径解析和分页收集默认放在 `DEBUG`，需要深查路径、目录、分页时再打开。

可以看到：

- Wiki 路径解析结果。
- 工作区命中结果。
- 目录节点命中结果。
- 每页节点数量。
- 收集到的文件节点。

找不到工作区或目录时会输出 `WARN`。

### 钉钉 HTTP 日志

HTTP 客户端日志用于判断外部钉钉接口是否调用成功。

默认只有失败会比较明显；打开 `DEBUG` 后可以看到：

```text
Calling DingTalk API, method=GET, api=/v2.0/wiki/nodes
DingTalk API call completed, method=GET, api=/v2.0/wiki/nodes, hasResponse=true
Downloading DingTalk export file, host=..., targetFile=...
Downloaded DingTalk export file, host=..., targetFile=..., bytes=...
```

注意：这里的 `api` 不包含 query 参数，下载日志也不会包含完整 URL。

## 常见排查方式

### 查看某个导出任务

先拿到接口返回的 `jobId`，然后在控制台或日志文件里搜索：

```text
jobId=exp_xxx
```

按时间顺序看：

1. 是否创建任务。
2. 是否开始执行。
3. 文档是否收集成功。
4. 计划里有多少待导出和跳过文档。
5. 调度是否开始和完成。
6. 是否有 WARN 或 ERROR。
7. 最终任务状态和成功/失败数量。

### 查看某个文档失败

使用 `dentryUuid` 或 `docName` 搜索：

```text
dentryUuid=xxx
docName=xxx
```

重点看：

- 是否发生重试。
- 是否出现轮询超时。
- 是否进入附件降级。
- 最终失败的 `errorCode` 和异常堆栈。

### 打开更详细日志

需要查看路径解析、分页、批量入库、单文档尝试、HTTP 调用摘要时，打开：

```powershell
$env:DINGTALK_LOG_LEVEL="DEBUG"
```

排查结束后建议恢复默认 `INFO`，避免控制台输出过多。

## 新模块加日志时怎么做

新增业务模块时，按这个顺序设计日志：

1. 找入口：Controller、Scheduler、Consumer、异步任务入口。
2. 找主线：创建、开始、处理、完成、失败。
3. 找外部依赖：HTTP、文件系统、消息队列、第三方接口。
4. 找批处理和重试点：分页、批量写入、轮询、重试、降级。
5. 定义稳定字段：业务 ID、对象名称、状态、数量、耗时。
6. 决定日志级别：默认只让关键生命周期出现在 `INFO`。
7. 检查敏感信息：不要打印凭证、令牌、完整临时链接和原始响应体。
8. 跑测试或启动验证：确认日志改动不影响业务行为。

建议优先使用 Lombok `@Slf4j`：

```java
@Slf4j
@Service
public class ExampleService {
    public void run(String jobId) {
        log.info("Started example job, jobId={}", jobId);
    }
}
```

日志消息建议使用稳定英文短句，字段名保持一致，便于搜索和以后接入日志平台。

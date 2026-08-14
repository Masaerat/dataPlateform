# 钉钉文档导出模块开发者文档

> 面向第一次接手项目的开发者。本文只展开“钉钉文档导出”内部实现；自动触发见 [定时同步模块](03-scheduled-sync.md)，外部客户端鉴权、幂等、ZIP 和下载生命周期见 [文档交付模块](02-document-delivery.md)。

## 1. 先用一句话讲明白

这个模块把“钉钉知识库里的一个目录”变成“服务器本地可读取、可重复利用的一组文档文件”。没有它，上层系统就必须自己理解钉钉知识库层级、等待异步导出、下载多种格式、处理图片和附件，还要解决超时、重试和半写文件问题。

## 2. 它在整个项目中的位置

```text
运维定时配置或外部系统提交 Wiki 路径 -> 定时同步/文档交付模块 -> [钉钉文档导出模块] -> 本地版本缓存 + 可读目录镜像 -> 文档交付模块按需生成 ZIP -> 外部系统下载
```

导出模块接收三项核心输入：`wikiPath`、是否递归 `includeSubfolders`、本地 `outputDirectory`。它返回 `jobId`，并把执行进度写入 MySQL。成功后，每篇文档的完整文件目录发布到 `outputDirectory/cache/` 下，上层交付模块根据数据库中的 `local_path` 找到这些文件；同时在 `outputDirectory/exported/` 发布按知识库层级组织的人工可读快照。

模块也暴露底层 API `/api/dingtalk/markdown-exports`，便于直接创建和查询导出任务。该 API 当前不经过文档交付客户端鉴权，生产部署时不能默认暴露给不受信网络。

## 3. 职责和边界

### 3.1 负责什么

- 把 `知识库名称/目录/子目录` 解析成工作区和目录段，并通过钉钉 OpenAPI 逐级定位。
- 分页读取目标目录节点，可选递归子目录。
- 为每篇文档生成独立任务，批量入库并受控并发执行。
- 导出 Markdown、DOCX 图片和常见顶层文件；处理引用文档和允许下载的附件。
- 根据远端版本、更新时间和本地缓存完整性决定导出或跳过。
- 通过 staging 目录和原子移动发布不可变版本缓存。
- 从不可变缓存发布按钉钉知识库目录组织的最新可读快照，并在报告中区分主动排除与真实失败。
- 记录 Job/Document 状态、实时进度、错误码、重试次数和同步状态。
- 应用启动时识别上一 JVM 遗留的活动 Job，将 Job 和其中仍活动的文档统一终结为可诊断的中断失败。
- 对远程下载执行 HTTPS、主机允许列表、DNS 公网地址、重定向和大小校验。

### 3.2 不负责什么

- 不管理外部调用方身份、API Key、Wiki 路径授权和租户隔离，这些属于文档交付模块。
- 不生成最终交付 ZIP，也不控制 ZIP 下载有效期。
- 不实现全文检索、RAG、内容理解或文档编辑。
- 不保证应用重启后继续执行原 Job；当前执行器位于本 JVM，重启后旧任务会失败终结，需要重新发起。
- 不负责多实例间共享本地缓存。

### 3.3 输入与输出

| 来源/调用方 | 输入 | 前置条件 | 输出 | 接收方 |
| --- | --- | --- | --- | --- |
| `DingtalkMarkdownExportController` | `wikiPath`、递归标志、输出根目录 | 操作人和钉钉凭证可用 | `jobId`、初始 `PENDING` | 直接 API 调用方 |
| `DingtalkScheduledSyncService` | 配置中的 Wiki 路径、递归标志、输出根目录 | 到达 Cron 时刻且同路径无近期活跃 Job | `jobId`、初始 `PENDING` | 定时同步模块日志、查询 API |
| `DocumentDeliveryServiceImpl` | 交付任务转换出的导出请求 | 客户端鉴权和路径授权已通过 | 导出 Job、文档记录、本地缓存 | 文档交付模块 |
| 钉钉 OpenAPI | 工作区、节点、导出任务和下载响应 | 应用具备权限 | 节点元数据、导出文件 | Collector、Worker |
| 本模块 | `DingtalkExportJob` 和文档计划 | MySQL/Flyway 可用 | 状态、计数、同步状态 | 查询 API、交付模块 |

## 4. 使用的技术以及具体用法

| 技术、库或模式 | 解决的问题 | 为什么选择 | 实际位置和调用方式 | 关键配置 |
| --- | --- | --- | --- | --- |
| Spring MVC | 提供创建和查询 HTTP 接口 | 当前项目是同步 MVC 单体 | `DingtalkMarkdownExportController` 调用 Service | `SERVER_PORT` |
| 进程内线程池 | 创建接口快速返回，后台执行耗时导出 | 当前规模下实现简单 | `dingtalkJobExecutor` 跑 Job，`dingtalkDocumentExecutor` 跑单文档 | `job-concurrency`、`export-concurrency` |
| MyBatis | 显式保存任务、文档和同步状态 | 条件更新和批量插入可控 | 三个 Mapper 接口配合三个 XML | `mapper-locations` |
| Flyway | 按版本建立数据库结构 | 保证环境结构一致 | V1、V2、V9 | `spring.flyway.*` |
| Apache HttpClient 5 | 下载大文件并控制连接目标、超时和重定向 | Spring 普通客户端难以覆盖全部下载安全边界 | `DingtalkHttpClient.downloadFile` | 连接/读取超时、允许主机、附件上限 |
| staging + 原子移动 | 避免其他线程看到半写缓存 | 发布成功与否清晰 | `ImmutableDocumentCachePublisher.publish` | 输出目录、临时目录 |
| 版本化不可变缓存 | 同一远端版本只发布一次，旧 Job 可安全复用 | 避免原地覆盖造成并发读取不一致 | `cache/<workspace>/<dentryUuid>/<versionKey>` | 远端版本和更新时间 |
| 状态机 | 让调用方看到异步进度与失败 | 任务跨多个远程和文件步骤 | Job/Document 枚举及 Mapper | 文档/Job 超时 |
| `ApplicationRunner` + 事务 | 在定时提交前对账上一进程遗留状态 | 原线程和 Future 无法跨 JVM 恢复 | `DingtalkExportRecoveryRunner` 调用 `DingtalkExportRecoveryService` | 单实例部署约束 |

“不可变缓存”指已发布版本目录不再被原地修改。新版本写到新的 `versionKey` 目录，旧版本仍保持完整；这样 ZIP 打包时不会读到一半旧、一半新的文件。

## 5. 代码地图

下表 Java 路径均相对于 `src/main/java/com/example/dataplatform/`，资源路径相对于 `src/main/resources/`。

| 代码位置 | 类型/符号 | 职责 | 谁调用它 | 它调用谁 |
| --- | --- | --- | --- | --- |
| `dingtalk/controller/DingtalkMarkdownExportController.java` | `create`、`get` | HTTP 入口和基础日志 | HTTP 调用方 | `DingtalkMarkdownExportService` |
| `dingtalk/service/impl/DingtalkMarkdownExportServiceImpl.java` | `create`、`runJob` | Job 创建、收集、计划、调度、发布和收尾 | Controller、交付模块 | Parser、Resolver、Collector、Planner、Scheduler、Mapper、Publisher |
| `dingtalk/service/impl/WikiPathParser.java` | `parse` | 拆分知识库名和目录段 | Service、交付路径解析器 | 无外部依赖 |
| `dingtalk/service/impl/DingtalkWikiPathResolver.java` | `resolve` | 逐级定位工作区和目录 UUID | Service | `DingtalkClient` |
| `dingtalk/service/impl/DingtalkDocumentCollector.java` | `collect` | 分页、递归收集文件节点 | Service | `DingtalkClient` |
| `dingtalk/policy/DingtalkDocumentScopePolicy.java` | `excludedExtension` | 统一识别不属于当前文本导出范围的顶层扩展名 | Planner、Worker、可读快照发布器 | 无外部依赖 |
| `dingtalk/service/impl/DingtalkDocumentIncrementalPlanner.java` | `createPlan` | 判定 `EXCLUDED`、`PENDING` 或 `SKIPPED` | Service | 范围策略、同步状态 Mapper、缓存校验器 |
| `dingtalk/service/impl/DingtalkDocumentTaskScheduler.java` | `process` | 并发执行、超时、取消迟到结果、刷新进度 | Service | Worker、进度 Service、文档 Mapper |
| `dingtalk/service/impl/DingtalkDocumentExportWorker.java` | `exportDocument` | 单文档格式判断、导出、转换、引用和附件 | Scheduler | `DingtalkClient`、文档/文件组件 |
| `dingtalk/service/cache/ImmutableDocumentCachePublisher.java` | `publish` | 校验 staging 并发布版本缓存 | Service | `DocumentCacheValidator`、文件系统 |
| `dingtalk/service/cache/ReadableDocumentSnapshotPublisher.java` | `publish` | 发布 `exported` 可读快照及排除/失败报告 | Service | 范围策略、缓存校验器、文件系统 |
| `dingtalk/recovery/DingtalkExportRecoveryRunner.java` | `run` | 记录启动边界并在应用启动后执行一次恢复 | Spring Boot | `DingtalkExportRecoveryService` |
| `dingtalk/recovery/DingtalkExportRecoveryService.java` | `failInterruptedJobs` | 事务性终结启动前遗留的活动 Job 和活动文档 | Recovery Runner | Job/Document Mapper |
| `dingtalk/client/DingtalkHttpClient.java` | `list*`、`submitExport`、`queryExportTask`、`downloadFile` | 真实钉钉调用与受限下载 | Resolver、Collector、Worker | 钉钉 OpenAPI、`SafeRemoteDownloadPolicy` |
| `component/document/*.java` | 转换与图片处理 | 从 DOCX 提取图片、改写 Markdown 引用 | Worker | ZIP/JDK 文件 API |
| `component/file/LocalExportWriter.java` | staging 和文档写入 | 生成 README、manifest 和配套目录 | Worker | 文件系统 |
| `resources/mapper/Dingtalk*.xml` | SQL | Job、Document、Sync State 持久化 | MyBatis Mapper | MySQL |

`DingtalkExportJobMapper.countRecentActiveByWikiPath` 是定时同步模块使用的只读扩展：它按 `wiki_path`、`PENDING/RUNNING` 状态和 `updated_at` 窗口计数，不改变导出 Job 状态机。`findActiveUpdatedBefore` 则只供启动恢复使用，查询 `updated_at` 严格早于本次启动边界的活动 Job，避免把本次进程刚创建的任务误判为遗留任务。

## 6. 子模块详解

### 6.1 HTTP 与 Job 编排

#### 解决什么问题

钉钉导出可能包含数百篇文档，HTTP 请求不能一直等待。Controller 接收请求后创建 Job，立刻返回 `jobId`；Service 在后台推进任务，查询接口随时读取当前进度。

#### 代码如何实现

1. `DingtalkMarkdownExportCreateRequest` 用 `@NotBlank` 校验 `wikiPath` 和 `outputDirectory`，`includeSubfolders` 默认 `true`。
2. `DingtalkMarkdownExportServiceImpl.create` 调用 `WikiPathParser.parse`，读取并校验 `operatorId`，生成 `exp_...` 格式 Job ID。
3. `SafePathUtil.resolveOutputRoot` 规范化输出根目录并阻止非法路径。
4. Service 插入 `dingtalk_export_job`，状态为 `PENDING`，然后把 `runJob(jobId)` 提交给 `dingtalkJobExecutor`。
5. `runJob` 把状态改为 `RUNNING`，依次执行定位、收集、计划、批量插入、调度、缓存发布和最终汇总。
6. 任一 Job 级异常会把 Job 置为 `FAILED`，写入 `error_code`、`message` 和结束时间。

#### 正常链路示例

输入 `wikiPath="研发知识库/平台/接口"`、`includeSubfolders=true`、`outputDirectory="E:/exports"`。Parser 得到工作区 `研发知识库` 和目录段 `[平台, 接口]`；接口先返回 `jobId`。后台找到对应目录，收集文档并把每篇文档写入文档表，最终 Job 查询返回文档总数和成功/失败计数。

#### 异常与边界

- 空路径或空输出目录：Controller 返回 `400 PARAM_ERROR`。
- 未配置操作人：Service 抛出 `PARAM_ERROR`。
- 工作区或目录不存在：分别返回 `DINGTALK_WORKSPACE_NOT_FOUND`、`DINGTALK_NODE_NOT_FOUND`。
- Job 线程执行异常：只终结当前 Job，不让异常返回到已经结束的创建请求。

#### 如何验证

自动测试：`DingtalkMarkdownExportControllerTests`、`DingtalkMarkdownExportCreateRequestValidationTests`、`DingtalkMarkdownExportServiceImplTests`。运行 `mvn -Dtest=DingtalkMarkdownExportControllerTests,DingtalkMarkdownExportServiceImplTests test`，预期全部通过。

### 6.2 Wiki 定位与文档收集

#### 解决什么问题

用户给的是人类可读路径，钉钉 API 使用工作区和节点 ID。该子模块负责把路径逐段翻译为远端 ID，并把目标目录下的文件变成稳定的内部模型。

#### 代码如何实现

- `WikiPathParser` 规范化斜杠并把首段作为 `workspaceName`，其余段作为 `folderPath`。
- `DingtalkWikiPathResolver` 分页查询工作区，按名称匹配后从根节点逐层查找目录。
- `DingtalkDocumentCollector` 分页读取子节点；文件节点转换为 `CollectedDingtalkDocument`，目录节点仅在 `includeSubfolders=true` 时递归。
- 内部模型保留 `dentryUuid`、文档名、来源相对路径、远端更新时间和版本，供增量计划使用。

#### 正常链路示例

路径 `研发知识库/平台` 先命中工作区 `研发知识库`，再在根节点中命中目录 `平台`。Collector 读取每页节点，把 `接口规范` 文件记录为 `dentryUuid=doc-123`、`sourcePath=[平台, 接口规范]`；若存在子目录 `历史版本`，递归开关决定是否继续读取。

#### 异常与边界

- 空段、只有斜杠或路径格式无效由 Parser 拒绝。
- 同名匹配按当前 Resolver 实现选择命中的节点；文档没有提供跨工作区唯一名称保证。
- 分页中的外部 API 失败会终止当前 Job，不产生部分文档计划。

#### 如何验证

对应测试：`WikiPathParserTests`、`DingtalkWikiPathResolverTests`、`DingtalkDocumentCollectorTests`。人工验证时用一个包含两层目录和至少一个子目录的隔离 Wiki，分别以递归开关 true/false 创建任务，比较 `totalDocs`。

### 6.3 增量计划、持久化与进度

#### 解决什么问题

重复导出所有内容成本很高。Planner 判断哪些文档可以复用，哪些必须重新导出；数据库让查询接口看到稳定进度，并为下一次 Job 保留同步事实。

#### 代码如何实现

1. Service 以 `outputDirectory/cache` 作为可信缓存根目录。
2. `DingtalkDocumentIncrementalPlanner.createPlan` 先用 `DingtalkDocumentScopePolicy` 判断顶层文件类型；`.able`、`.amind`、`.dlink`（大小写不敏感）直接生成 `EXCLUDED`，不会查询缓存或进入调度器。
3. 其余文档再查询 `dingtalk_document_sync_state`：没有同步状态、远端版本/时间变化、缓存目录缺失或校验失败时生成 `PENDING`；版本相同且缓存完整时生成 `SKIPPED`。
4. Service 每 500 条调用 `DingtalkExportDocumentMapper.batchInsert`，避免单条 SQL 无限增长。
5. Scheduler 只执行 `PENDING`，`DingtalkExportProgressService` 按文档状态聚合并回写 Job 的五个计数。
6. 导出成功并完成缓存发布后，Service 更新 `dingtalk_document_sync_state`；失败不会覆盖上一次成功状态。

Job 状态：`PENDING -> RUNNING -> SUCCESS | PARTIAL_SUCCESS | FAILED`。文档状态：`PENDING -> RUNNING -> SUCCESS | FAILED`，也可以在计划阶段直接成为 `SKIPPED` 或 `EXCLUDED`。`EXCLUDED` 计入 `totalDocs`，但不计入导出成功数或失败数。

#### 正常链路示例

远端 `doc-123` 的版本仍为 `v8`，同步表记录的 `local_path` 位于可信缓存根，README 与 manifest 完整且 manifest 的 `dentryUuid` 匹配。Planner 生成 `SKIPPED`，不提交远端导出，但该文档仍属于可交付文档。若 README 被手工删除，缓存校验失败，下一次计划改为 `PENDING` 并重新导出。

#### 异常与边界

- Job 文档数超过 `document-delivery.max-documents-per-job` 时，导出 Job 以 `DOCUMENT_DELIVERY_LIMIT_EXCEEDED` 失败。
- 单文档失败只增加 `failed_docs`；存在成功和失败时 Job 为 `PARTIAL_SUCCESS`。主动排除不会制造失败数。
- 进度以文档表为事实来源，不根据线程内计数猜测。

#### 如何验证

对应测试：`DingtalkDocumentIncrementalPlannerTests`、三个 Mapper 测试、`DingtalkExportProgressServiceTests`、`DingtalkExportCapacitySmokeTests`。容量测试命令：`mvn -Dsmoke.enabled=true -Dsmoke.doc-count=1000 -Dtest=DingtalkExportCapacitySmokeTests test`。

### 6.4 单文档导出、转换与本地化

#### 解决什么问题

钉钉文档可能是 Markdown 可导出文档，也可能是 Excel、PDF 等文件；Markdown 内还可能引用图片、钉钉文档和普通附件。Worker 把这些远端内容整理为一个自包含目录。

#### 代码如何实现

1. Scheduler 把文档状态改为 `RUNNING`，调用 `DingtalkDocumentExportWorker.exportDocument`。
2. Worker 在 `.staging/<jobId>/<dentryUuid>` 下准备独占临时目录。
3. 对具有明确扩展名的顶层文件选择对应导出格式；`.axls` 转为 `xlsx`。正常链路中 `.able`、`.amind`、`.dlink` 已在 Planner 标记为 `EXCLUDED`；Worker 仍做一次防御检查，若被直接调用也立即返回 `EXCLUDED`，不请求钉钉、不重试且不写错误码。
4. 普通文档先导出 Markdown，再导出 DOCX 提取图片，`MarkdownImageLocalizer` 把图片引用改为 `assets/`。
5. Markdown 中的钉钉文档链接递归导出到 `references/`；具有受支持扩展名的 HTTPS 文件下载到 `attachments/`。
6. 如果钉钉提示“只能导出为某格式”，Worker 按提示降级为顶层文件或引用附件。
7. `LocalExportWriter.writeDocument` 写 `README.md`、`manifest.json` 以及按需目录。
8. 成功返回本地 staging 路径；失败记录错误码、消息、重试次数和结束时间。

#### 正常链路示例

文档正文包含一张图片、一个钉钉文档链接和一个 `.pdf` 链接。Worker 下载 Markdown 和 DOCX，从 DOCX 提取图片到 `assets/`，递归导出引用到 `references/引用名/README.md`，在下载策略通过后把 PDF 放到 `attachments/`，最后改写正文链接并生成 manifest。

#### 异常与边界

- 临时网络错误、下载失败和轮询超时按配置最多重试 2 次，退避从 3 秒增长到最多 30 秒。
- 权限、资源不存在和无效参数不会盲目重试；明确位于当前范围外的三种顶层扩展名不会进入失败或重试链路。
- 引用或附件失败通常保留原链接并写 warning，不让整篇主文档必然失败。
- 循环引用通过访问中的 `dentryUuid` 集合阻止无限递归。
- Scheduler 的单文档超时默认 600 秒；超时后写 `DINGTALK_EXPORT_TIMEOUT`，迟到结果不能覆盖超时终态。

#### 如何验证

对应测试：`DingtalkDocumentExportWorkerTests`、`DingtalkDocumentTaskSchedulerTests`、`DocxToMarkdownConverterTests`、`LocalExportWriterTests`。人工测试应检查 README 链接能离线打开、manifest UUID 正确、失败附件保留原链接且 warning 可见。

### 6.5 缓存发布与远程下载安全

#### 解决什么问题

缓存若原地写入，交付模块可能在文件未完成时开始打包；远程链接若未经限制，可能访问内网地址或下载无限大文件。该子模块把“完整发布”和“安全下载”设为强制边界。

#### 代码如何实现

- `DocumentCacheValidator` 要求目录位于可信根下、路径链没有符号链接、README 与 manifest 都是普通文件、manifest 的 `dentryUuid` 与记录一致。
- `ImmutableDocumentCachePublisher` 根据远端版本和更新时间生成 16 位 `versionKey`，发布到 `cache/<workspace-safe-hash>/<dentryUuid>/<versionKey>`。
- 64 个进程内条带锁加文件锁保护并发发布；目标已存在时验证并复用，目标不存在时使用 `ATOMIC_MOVE`。
- `SafeRemoteDownloadPolicy` 只接受 HTTPS、精确允许列表主机和全部为公网的 DNS 地址。
- `DingtalkHttpClient` 最多跟随 5 次重定向，每一跳重新校验；检查响应 `Content-Length`，并在流式读取时再次计数。
- 下载先写 `.part`，成功后移动为正式文件；超限、中断或异常删除临时文件。日志只记录主机，不记录完整签名 URL。

#### 正常链路示例

两个并发 Job 导出同一文档同一版本。第一个 Job 持锁发布缓存；第二个等待后发现目标已存在，重新校验缓存并删除自己的 staging，二者最终指向同一个完整版本目录。

#### 异常与边界

- 允许列表为空时所有远程文件下载都被拒绝，包括钉钉导出结果。
- DNS 包含回环、私网、链路本地、IPv6 ULA 或组播地址时拒绝。
- 目录或锁文件是符号链接、manifest 不匹配、目标越过可信根时拒绝发布。
- 原子移动不受文件系统支持时发布失败，不降级成可能暴露半成品的复制。

#### 如何验证

对应测试：`ImmutableDocumentCachePublisherTests`、`SafeRemoteDownloadPolicyTests`、`DingtalkHttpClientTests`。测试覆盖主机、DNS、重定向、头部/流式大小限制、读取停滞、临时文件清理、并发复用和符号链接。

### 6.6 应用启动时恢复中断任务

#### 解决什么问题

导出执行在线程池和当前 JVM 中。进程被关闭时，数据库里的 Job 或文档可能停在 `PENDING/RUNNING`，但实际已经没有线程能继续执行。定时同步会把这种记录当成同路径活动任务并跳过，所以服务看起来像“不再导出”。运行期的快速失败和超时收尾依赖原线程仍在执行，无法覆盖 JVM 已退出的情况。

#### 代码如何实现

1. Spring 构造 `DingtalkExportRecoveryRunner` 时立即记录 `startupCutoff`，这个时间点是区分旧进程记录和本次进程新任务的边界。
2. 应用启动完成后，最高优先级 `ApplicationRunner` 调用 `DingtalkExportRecoveryService.failInterruptedJobs(startupCutoff)` 一次。
3. `findActiveUpdatedBefore` 只查询 `updated_at < startupCutoff` 且状态为 `PENDING/RUNNING` 的 Job；终态 Job 和边界之后创建的 Job 不参与恢复。
4. 对每个遗留 Job，只把 `PENDING/RUNNING` 文档改为 `FAILED`，写入 `DINGTALK_EXPORT_INTERRUPTED`、中断说明和结束时间，同时清空可能不可信的 `local_path`。
5. 已经 `SUCCESS/SKIPPED/EXCLUDED/FAILED` 的文档保持原状态和原错误；随后按文档表重新计算 Job 的总数、成功数和失败数，清零活动计数，并把 Job 终结为 `FAILED/DINGTALK_EXPORT_INTERRUPTED`。
6. 整批恢复在一个事务中执行。数据库更新失败会回滚并导致启动失败，避免只终结部分记录后继续接受定时任务。

#### 正常链路示例

旧进程留下一个 `RUNNING` Job，其中一篇文档已 `SUCCESS`，一篇仍 `RUNNING`。新进程启动后保留成功文档，把活动文档标为中断失败，把 Job 标为 `FAILED`，计数变为 `total=2/exported=1/failed=1/pending=0/running=0`。下一次 Cron 查询同路径时不再把该 Job 当作活动任务，可以创建新的增量导出 Job；新 Job 仍可复用此前已经完整发布的成功缓存。

#### 异常与边界

- 恢复是“终结后重建”，不是续跑；远端钉钉导出任务和本地 staging 不会自动接续或清理。
- `updated_at == startupCutoff` 的记录不恢复；严格小于边界避免误伤同一启动过程创建的新 Job。
- 当前设计以单实例为前提。多个实例共享数据库时，新启动实例可能把另一个存活实例的旧活动 Job 标失败，不能直接用于多实例部署。
- 恢复仅处理活动 Job 下面的活动文档；终态 Job 下意外残留的活动文档不会被擅自改写，需要作为数据一致性问题单独排查。

#### 如何验证

`DingtalkExportRecoveryServiceTests` 覆盖旧 `PENDING/RUNNING` Job、活动文档终结、终态文档保留、终态 Job 跳过、启动边界之后 Job 跳过和计数重算；`DingtalkExportRecoveryRunnerTests` 验证 Runner 使用构造时刻作为边界；`DingtalkExportMapperTests` 验证查询的状态与严格时间边界。

## 7. 核心调用链与数据流

```mermaid
sequenceDiagram
    participant Caller as 调用方
    participant Api as 导出 Controller
    participant Service as 导出 Service
    participant DingTalk as 钉钉 OpenAPI
    participant Worker as 文档 Worker
    participant Cache as 缓存发布器
    participant DB as MySQL
    Caller->>Api: POST wikiPath/outputDirectory
    Api->>Service: create(request)
    Service->>DB: INSERT Job(PENDING)
    Service-->>Caller: jobId
    Service->>DingTalk: 定位工作区和目录、分页收集
    Service->>DB: 批量 INSERT 文档计划
    Service->>Worker: 并发导出 PENDING 文档
    Worker->>DingTalk: 提交、轮询并下载
    Worker->>Worker: 转换、本地化、写 staging
    Service->>Cache: 校验并原子发布
    Cache-->>Service: published path/versionKey
    Service->>DB: 更新文档、同步状态和 Job 计数
```

创建请求只等待 Job 入库，不等待远端操作。后台收集完成后，每篇文档拥有独立状态；Worker 完成的只是 staging 内容，只有 Publisher 成功后才把 `local_path` 作为长期同步状态。任何失败都沿 `BusinessException(ErrorCode)` 转换为文档或 Job 错误，查询接口从数据库返回结果。

## 8. 数据、接口与配置

### 8.1 数据结构

| 表 | 核心字段 | 生命周期与一致性 |
| --- | --- | --- |
| `dingtalk_export_job` | `job_id`、路径、输出目录、状态、五个计数、`error_code`、时间 | 一次导出一个 Job；状态和计数由 Service/Progress 更新 |
| `dingtalk_export_document` | `job_id`、`dentry_uuid`、来源路径、版本、`local_path`、状态、重试、错误 | `(job_id,dentry_uuid)` 唯一；每次 Job 各有一条 |
| `dingtalk_document_sync_state` | 工作区、`dentry_uuid`、远端版本/时间、缓存路径、最后成功 Job | `(workspace_name,dentry_uuid)` 唯一；只由成功发布更新 |

迁移来源：V1 创建 Job/Document，V2 添加远端版本并创建 Sync State，V9 为 Job 增加错误码。MyBatis XML 是真实 SQL 契约，不要只改实体不改 resultMap 和 SQL。

### 8.2 接口契约

```http
POST /api/dingtalk/markdown-exports
Content-Type: application/json

{"wikiPath":"知识库/目录","includeSubfolders":true,"outputDirectory":"E:/exports"}
```

响应：`{"jobId":"exp_...","status":"PENDING"}`。查询使用 `GET /api/dingtalk/markdown-exports/{jobId}`，返回状态、路径、输出目录、五个计数、时间、错误码和消息。不存在时为 `EXPORT_JOB_NOT_FOUND`。

### 8.3 配置

| 环境变量 | 默认值 | 错误配置表现 |
| --- | --- | --- |
| `DINGTALK_APP_KEY` / `DINGTALK_APP_SECRET` | 空 | 首次真实 API 调用时 `DINGTALK_AUTH_FAILED` |
| `DINGTALK_OPERATOR_ID` | 空 | 创建导出时参数错误 |
| `DINGTALK_JOB_CONCURRENCY` | 2 | 过低积压；非法值可能导致线程池初始化失败 |
| `DINGTALK_EXPORT_CONCURRENCY` | 3 | 影响单文档吞吐和钉钉压力 |
| `DINGTALK_EXPORT_POLL_INTERVAL_SECONDS` | 2 | 过低增加请求，过高增加完成延迟 |
| `DINGTALK_EXPORT_POLL_TIMEOUT_SECONDS` | 300 | 到期产生导出超时 |
| `DINGTALK_HTTP_CONNECT_TIMEOUT_SECONDS` | 10 | 连接建立上限 |
| `DINGTALK_HTTP_READ_TIMEOUT_SECONDS` | 120 | 响应或流停滞上限 |
| `DINGTALK_EXPORT_MAX_RETRY_COUNT` | 2 | 临时失败重试上限 |
| `DINGTALK_RETRY_INITIAL_DELAY_SECONDS` / `MAX_DELAY_SECONDS` | 3 / 30 | 指数退避边界 |
| `DINGTALK_DOCUMENT_TIMEOUT_SECONDS` | 600 | Scheduler 单文档总上限 |
| `DINGTALK_JOB_TIMEOUT_SECONDS` | 7200 | Job 活跃文档和交付恢复阈值 |
| `DINGTALK_ALLOWED_DOWNLOAD_HOSTS` | 空 | 空值拒绝所有下载；必须列全重定向主机 |
| `DOCUMENT_DELIVERY_MAX_ATTACHMENT_SIZE_BYTES` | 100 MiB | 下载超限失败；兼容旧 `DINGTALK_MAX_ATTACHMENT_SIZE_BYTES` |
| `DINGTALK_TEMP_DIRECTORY` | 系统临时目录 | 不可写时转换/下载失败 |

## 9. 并发、容量与健壮性

- Job 与文档使用两个独立线程池，防止一个大 Job 完全占用编排线程；队列满后的生产行为尚无专门降级协议。
- 文档记录每 500 条批量插入；默认交付上限 1000 篇。容量 smoke 只模拟收集、调度和数据库进度，不覆盖真实网络与转换。
- 单文档有轮询超时、整体超时、有限重试和迟到结果保护；Job 收尾会把过期活跃文档标失败。
- 启动恢复以最高 `ApplicationRunner` 顺序终结上一 JVM 遗留的活动 Job；启动边界保护本次进程新建任务，恢复事务失败时应用不会带着不完整对账继续启动。
- 部分文档失败不会抹掉成功结果；Job 以 `PARTIAL_SUCCESS` 明确表达部分成功。
- 日志用 `jobId`、`dentryUuid`、状态和计数串联；敏感 URL 和凭证不记录。
- 当前没有 Micrometer 指标、追踪、告警、任务取消、持久化背压和多实例协调。

## 10. Task 实现记录

### Task 2026-07-28：钉钉手动导出 MVP

- 背景与目标：项目原先只有框架，需要用一次 HTTP 请求把 Wiki 目录真实导出到本地，并能查询异步进度。
- 增强前：没有业务实体、表、Controller、钉钉客户端或本地输出。
- 增强后：创建 Job 后异步定位 Wiki、收集文档、逐篇导出并写本地目录，查询接口返回进度。
- 方案与取舍：采用单体内两个线程池和 MySQL 状态，而没有引入消息队列；优点是最小闭环快，代价是重启不能续跑。
- 实现步骤：先建立 Job/Document 领域模型和迁移，再实现路径解析/发现、文件写入和单文档 Worker，最后由 Service 编排并由 Controller 暴露。
- 代码改动：核心文件包括 `DingtalkMarkdownExportServiceImpl`、`WikiPathParser`、`DingtalkWikiPathResolver`、`DingtalkDocumentCollector`、`DingtalkDocumentExportWorker`、三个 Mapper 与 V1。
- 链路与数据：请求生成 Job，收集结果转换为文档行，文档独立进入终态，Job 汇总计数。
- 自动化测试：Controller、DTO、Parser、Resolver、Collector、Worker、Mapper 和 Service 测试；当前全量回归包含这些场景并通过。
- 人工测试：配置隔离 Wiki 和输出目录，POST 创建，轮询 GET，确认输出文件和数据库计数一致；失败时按 `jobId` 查日志和两张任务表。
- 影响与限制：底层 API 无客户端鉴权，执行依赖当前进程和本地磁盘。

### Task 2026-07-30：增量复用、超时重试与安全日志

- 背景与目标：全量重复导出成本高，单篇卡住会拖住 Job，缺少稳定业务日志也难定位。
- 增强前：Job 不能跨次复用，失败恢复和实时计数较弱，日志不足以串联路径、调度和 HTTP。
- 增强后：同步状态驱动 `PENDING/SKIPPED`，单文档和 Job 有超时，临时失败有限重试，日志覆盖创建、收集、计划、调度、下载和终态。
- 方案与取舍：用远端版本/时间和本地文件共同判断，而不是只信远端元数据；以数据库状态聚合进度，而不是线程内计数。
- 实现步骤：增加 V2 与同步 Mapper，加入 Planner；在 Scheduler 增加 Future 超时和迟到结果保护；在 Worker 增加错误分类和指数退避；统一日志级别与脱敏规则。
- 代码改动：`DingtalkDocumentIncrementalPlanner`、`DingtalkDocumentTaskScheduler`、`DingtalkExportProgressService`、`application.yml`、V2 及对应测试。
- 链路与数据：成功文档更新长期同步状态；失败不覆盖旧成功；实时聚合回写 `pending/running/exported/failed`。
- 自动化测试：Planner 5 类场景、Scheduler 超时/迟到场景、Worker 重试和 Progress 聚合均由现有测试覆盖。
- 人工测试：连续运行同一路径两次，第二次应出现 `SKIPPED`；删除本地缓存 README 后再次执行应重新导出。
- 影响与限制：依赖钉钉提供的版本/更新时间质量；容量基线仍不是生产实测。

### Task 2026-08-04/05：不可变缓存与远程下载安全

- 背景与目标：交付模块会并发读取导出文件，原地覆盖和不受控 URL 会带来半成品、路径欺骗、SSRF 和超大下载风险。
- 增强前：本地输出以可变目录为主，下载校验和并发发布边界不足。
- 增强后：完整 staging 经校验后原子发布为版本缓存；所有下载执行 HTTPS、允许主机、DNS、逐跳重定向和双层大小校验。
- 方案与取舍：缓存版本目录不可变且发布失败就整体失败，不使用复制降级；下载域名采用精确允许列表，不支持通配符。
- 实现步骤：增加 `DocumentCacheValidator` 和 `ImmutableDocumentCachePublisher`；Worker 写 staging；成功后更新 `local_path`；`SafeRemoteDownloadPolicy` 与 Apache HttpClient 共享校验后地址；下载改为 `.part` 加原子移动。
- 代码改动：两个 cache 类、`DingtalkMarkdownExportServiceImpl.publishSuccessfulDocumentsAndUpdateSyncState`、`DingtalkHttpClient.downloadFile`、`SafeRemoteDownloadPolicy`、附件限制配置与测试。
- 链路与数据：只有发布成功的版本路径进入同步状态；重定向每跳复验；异常删除临时文件并返回稳定错误码。
- 自动化测试：缓存发布 7 个测试、下载客户端 13 个测试、安全策略 5 个测试，当前全量回归通过。
- 人工测试：允许一个真实下载域名并导出含附件文档；再移除域名，预期附件被拒绝且无残留 `.part`；不要在日志中粘贴真实 URL。
- 影响与限制：部署必须维护域名列表；本地缓存仍不适合无共享盘的多实例。

### Task 2026-08-06：按大模块重建开发者文档

- 背景与目标：原开发资料分散在大纲、Spec、Plan 和聚合手册中，新人难以区分历史计划与当前实现；目标是形成一份只属于导出模块、能从业务链路讲到代码和排障的长期文档。
- 增强前：导出说明与交付说明混在聚合手册或历史文件里，缺少按子模块展开的当前实现和可追溯增强记录。
- 增强后：本文件成为导出模块唯一开发者文档，覆盖职责、技术、代码地图、五个子模块、数据/接口/配置、并发容量、三组功能演进和排障扩展。
- 方案与取舍：保留能解释当前设计的 Task 记录，删除重复 Spec/Plan 流水账；共享组件只在实际参与导出链路时展开，不另建虚假的业务模块。
- 实现步骤：从当前 Java、Mapper、Flyway、配置、测试和 Git 历史核对事实；按真实执行顺序重写；与文档交付模块通过链接和契约协作。
- 代码改动：没有修改业务代码；文档改动为 `docs/modules/01-dingtalk-export.md`、AI 项目事实和 README 入口。
- 链路与数据：运行行为、接口、表、状态和配置均未改变；只改变知识组织方式。
- 自动化测试：2026-08-06 运行 `mvn test`，共 173 个测试，172 通过、0 失败、0 错误、1 个容量 smoke 默认跳过；Markdown 链接、围栏和 `git diff --check` 通过。
- 人工测试：从 README 打开本文件，按核心链路逐项定位类、表、配置和测试；预期所有名称可在当前仓库找到。失败时记录断链或不存在的符号并修正文档。
- 影响与限制：未执行真实钉钉调用；文档准确性仍需在真实租户验收时继续校正。

### Task 2026-08-06：支持定时同步模块复用导出链路

- 背景与目标：新增的定时同步模块需要在提交前判断同一 Wiki 路径是否已有近期活跃导出，同时所有实际导出仍走本模块既有入口。
- 增强前：Job Mapper 只能按 `jobId` 查询，外部编排无法低成本判断同路径活跃任务。
- 增强后：Mapper 可按路径、`PENDING/RUNNING` 状态和更新时间窗口计数；定时模块随后调用现有 `DingtalkMarkdownExportService.create`，不会产生第二套导出逻辑。
- 方案与取舍：只增加只读查询，没有增加新字段、迁移或唯一约束；符合单实例 MVP，但多实例下查询和插入仍不是原子操作。
- 实现步骤：在 Mapper 接口与 XML 增加 `countRecentActiveByWikiPath`，由定时模块传入基于 `job-timeout-seconds` 计算的窗口下界，并用 H2 Mapper 测试覆盖路径、状态和陈旧 Job。
- 代码改动：`DingtalkExportJobMapper.java`、`DingtalkExportJobMapper.xml`、`DingtalkExportMapperTests.java`。
- 链路与数据：新增查询只读 Job 表；真正创建后仍执行 `create -> INSERT PENDING -> runJob` 原链路，现有状态和缓存契约不变。
- 自动化测试：2026-08-06 全量 `mvn test` 共 179 个测试，178 通过、1 个容量 smoke 默认跳过。
- 人工测试：保持一个同路径 Job 为活跃状态，等待定时触发应跳过；Job 进入终态后下次触发应创建新 Job，并由增量 Planner 跳过未变化文档。
- 影响与限制：没有触发来源字段；本 Task 当时只允许陈旧记录超时后不再阻塞，后续 2026-08-07 Task 已增加启动恢复来终结上一进程遗留记录。

### Task 2026-08-07：完善钉钉导出中断恢复

- 背景与目标：运行期已有快速失败、单文档超时和 Job 收尾，但 JVM 退出后这些逻辑无法继续执行，数据库可能永久保留假活动状态并让定时同步跳过；目标是在应用启动时把上一进程遗留工作明确终结。
- 增强前：重启后旧 `PENDING/RUNNING` Job 只能等近期活跃窗口过期，记录本身仍不终结；相同 Wiki 路径的定时同步在窗口内持续跳过。
- 增强后：启动时一次性把启动边界前的活动 Job 标为 `FAILED/DINGTALK_EXPORT_INTERRUPTED`，只终结其中活动文档并保留已有终态；恢复完成后定时去重继续正常生效。
- 方案与取舍：选择失败终结而非续跑，因为原线程、Future 和远端轮询上下文不能跨 JVM 恢复；使用 Runner 构造时刻而非恢复执行时刻作为边界，防止启动期间新任务被扫描；未删除定时去重，也未增加数据迁移。
- 实现步骤：增加专用错误码；为 Job Mapper 增加严格启动边界查询；新增最高优先级 Recovery Runner 和事务 Recovery Service；按文档真实状态重算 Job 计数；补 Service、Runner 和 Mapper 回归测试。
- 代码改动：`ErrorCode.DINGTALK_EXPORT_INTERRUPTED` 提供稳定诊断码；`DingtalkExportJobMapper.findActiveUpdatedBefore` 和 XML 选择遗留 Job；`DingtalkExportRecoveryRunner` 保存边界并触发；`DingtalkExportRecoveryService` 更新文档和 Job；对应测试验证状态、计数、边界和保留语义。
- 链路与数据变化：应用启动 -> 查询旧活动 Job -> 终结活动文档 -> 重算并终结 Job -> 定时同步查询近期活动 Job。没有新增表或字段，不修改已发布缓存和长期同步状态。
- 自动化测试：2026-08-07 使用 Java 21、Maven 3.9.9 运行恢复/Mapper/定时同步 11 个针对性测试全部通过；全量 `mvn test` 共 182 个测试，181 通过、0 失败、0 错误、1 个容量 smoke 默认跳过。
- 人工测试：在测试库准备一个旧 `RUNNING` Job 和活动文档，停止服务后重启；预期两者出现 `DINGTALK_EXPORT_INTERRUPTED` 且活动计数清零，已有成功文档不变；等待下一次 Cron，预期同路径可创建新 Job。
- 影响与限制：未调用真实钉钉、未修改生产数据库；不续跑、不清理 staging；明确只支持单实例，共享数据库的多实例需要任务所有权协议。

## 11. 排障手册

| 现象 | 最可能原因 | 查看位置 | 定位步骤 | 处理或恢复 |
| --- | --- | --- | --- | --- |
| 创建即参数错误 | 路径、目录或操作人为空 | Controller 响应、`WikiPathParser`、配置 | 核对请求和 `DINGTALK_OPERATOR_ID` | 修正后新建 Job |
| 找不到知识库/目录 | 名称层级错误或操作人无权限 | Resolver WARN、Job `error_code` | 从工作区首段开始逐级核对 | 修正路径或权限 |
| Job 长期 RUNNING | 当前进程仍在执行、线程拥塞、远端轮询或启动恢复未成功 | Job/Document 表、Scheduler 与启动恢复日志 | 查进程启动时间、Job `updated_at`、活动计数和 `DINGTALK_EXPORT_INTERRUPTED` | 当前任务先等超时；确认是旧进程遗留时检查恢复事务和数据库权限后重启 |
| 同一文档反复导出 | 远端版本变化或缓存校验失败 | Sync State、Planner DEBUG | 核对版本、`local_path`、README、manifest UUID | 恢复完整缓存或重新导出 |
| 附件不下载 | URL 无受支持扩展、主机/DNS/大小被拒绝 | Worker warning、HttpClient 日志 | 只记录并核对 host、重定向和上限 | 更新精确允许列表或保留原链接 |
| 缓存发布失败 | staging 不完整、符号链接、跨盘不支持原子移动 | Publisher 异常、目录结构 | 检查 README/manifest、磁盘和挂载 | 清理受管 staging 后重试 |
| Flyway 建表失败 | 业务表与 history 被部分删除 | 启动日志、`flyway_schema_history` | 比较 V1/V2/V9 与数据库 | 开发环境整体重建，生产按迁移流程修复 |

## 12. 如何继续扩展

- 新增顶层格式：从 `DingtalkDocumentExportWorker` 的扩展名与目标格式映射开始，补充钉钉错误提示降级、文件名、大小和 Worker 测试；不得绕过下载策略。
- 新增引用类型：扩展链接识别时要保留循环引用保护、warning 降级和目录清理，并验证 Markdown 改写。
- 扩展容量：除调整 `max-documents-per-job`，还要测钉钉限流、线程池队列、MySQL 批量时间、磁盘峰值、超时、失败隔离和日志量。
- 改为对象存储：以 `ImmutableDocumentCachePublisher` 为替换边界，保持“完整校验后发布”和版本不可变契约，再同步修改交付模块的包来源。
- 增加底层 API 鉴权：不要复用交付客户端路径权限而不分析语义；先确认哪些调用方需要直接导出、如何限制任意输出目录。

已知限制：底层 API 未鉴权；无取消/续跑；启动恢复与本地缓存均为单实例模型；无生产指标和真实网络容量基线。触发多实例、高可用或大量并发 Job 需求时，应先重新评估任务所有权、执行器与存储架构。

## 13. Task 2026-08-10：发布知识库可读目录镜像

- 背景与目标：不可变缓存发布后，`local_path` 指向 `cache/<workspace-hash>/<dentryUuid>/<versionKey>`，适合增量复用和程序读取，但人工无法按钉钉知识库目录浏览。新增 `exported` 镜像，同时保留缓存及数据库契约。
- 输出结构：`outputDirectory/cache` 仍是唯一规范缓存；`outputDirectory/exported/<workspace>/<folder...>` 是给人查看的最新快照；构建过程使用 `.readable-staging`，替换时短暂使用 `.readable-backup`，工作区锁文件位于 `.readable-locks`。
- 发布顺序：Worker 完成 -> `ImmutableDocumentCachePublisher` 发布 `SUCCESS` 缓存并更新同步状态 -> 重新读取本 Job 全部文档 -> `ReadableDocumentSnapshotPublisher` 复制 `SUCCESS/SKIPPED` 缓存并记录 `EXCLUDED/FAILED` -> 替换受管快照范围 -> 结束 Job。可读发布失败会让 Job 进入 `FAILED`，已经发布的不可变缓存保持有效。
- 路径语义：根知识库任务替换 `exported/<workspace>`；子目录任务只替换 `exported/<workspace>/<configured-folder...>`，保留兄弟子目录和其他知识库。Windows 非法字符经过安全化；可能冲突的名称使用稳定短哈希区分，并记录到报告。
- 内容与报告：每篇可用文档复制完整缓存目录，包括 `README.md`、`manifest.json`、`assets`、`attachments` 和 `references`。`_export-report.json` 的 `excludedDocuments` 保存主动排除项的 UUID、名称、来源路径、`reasonCode=UNSUPPORTED_TOP_LEVEL_EXTENSION` 和扩展名；`failedDocuments` 只保存真实导出失败的 UUID、名称、来源路径和错误码。两类记录都不复制旧内容，也不写可能包含敏感 URL 的原始错误消息。
- 安全与一致性：发布前重新校验 `local_path` 必须位于 `cache` 且 manifest UUID 匹配；复制时拒绝符号链接和越界路径；同一输出根目录下同一工作区通过进程锁和文件锁串行发布；先完整构建再以备份/恢复方式替换旧快照。
- 自动化验证：`ReadableDocumentSnapshotPublisherTests` 覆盖根层级、子树替换、`SKIPPED` 复用、失败报告、旧文件清除、缓存不变、越界路径、符号链接、名称冲突和多工作区隔离；编排测试验证发布器接收最新的成功及跳过记录。2026-08-10 全量 `mvn test` 共 189 个测试，188 通过、0 失败、0 错误、1 个容量 smoke 默认跳过。
- 明确限制：钉钉空目录没有持久化到数据库，因此本 Task 不能恢复空目录；历史版本曾写在 `outputDirectory` 根部的旧可读文件夹不自动删除，只管理新增的 `exported`；`exported` 是最新人工快照，不替代 ZIP 交付和 `local_path`。

## 14. Task 2026-08-14：区分主动排除与真实导出失败

- 背景与目标：Task 14 的真实 RAG 构建被旧 `_export-report.json` 中 20 条 `failedDocuments` 阻断。逐条核对后发现其中 19 条是当前钉钉导出 API 明确不支持的非文本对象（13 个 `.able`、5 个 `.dlink`、1 个 `.amind`），只有 1 个 `.xlsx` 属于本应支持但实际失败的文档。本 Task 要让导出端生成可信分类，避免 RAG 把“产品范围外”误认为“导出链路故障”。
- 增强前：`.able/.amind/.dlink` 进入 Worker 后以 `DINGTALK_EXPORT_FAILED` 终止，与网络、权限、转换或 `.xlsx` 导出失败混在 `failedDocuments` 中；下游无法判断该不该阻断索引。
- 增强后：`DingtalkDocumentScopePolicy` 以大小写不敏感规则识别三种扩展名；Planner 直接创建 `EXCLUDED` 文档计划，Worker 对绕过 Planner 的直接调用做相同防御。排除项不调用钉钉、不重试、不写 `errorCode/errorMessage/localPath`，计入 Job 总文档数但不计入成功或失败数。
- 报告契约：`ReadableDocumentSnapshotPublisher` 只允许范围策略能解释的文档使用 `EXCLUDED`，否则拒绝发布，防止普通失败伪装成排除项。新版 `_export-report.json` 新增 `excludedDocuments`；原 `failedDocuments` 保持字段名和语义，因此旧消费者仍能读取失败列表，新消费者可以严格区分两类结果。
- 状态与持久化：没有新增数据库字段或迁移；`DingtalkExportDocumentStatus.EXCLUDED` 通过现有字符串状态列和 MyBatis result map 往返。`DingtalkExportProgressService` 将它纳入 `totalDocs`。文档交付打包仍只消费 `SUCCESS/SKIPPED`，所以排除对象不会进入 ZIP；它目前也不会出现在 ZIP 原有失败清单中，这是本 Task 不跨入交付模块的已知边界。
- 自动化验证：范围策略、状态枚举与 H2 Mapper、Planner、Worker、进度统计、可读快照报告以及 RAG 下游联合测试共 49/49 通过。完整 `mvn clean test` 共 338 个测试，319 通过、19 个条件 smoke 跳过、0 失败、0 错误。
- 真实快照事实：磁盘上的 exported 仍由旧代码生成，所以只读 smoke 仍得到 `documents=459`、`exclusions=0`、`coverageFailures=20`、`issues=0`；代码不会根据旧失败项文件名偷偷重分类。必须用新版重新同步后，才预计得到 19 条可信排除项；剩余 `.xlsx` 只有成功导出或被真实修复后，`failedDocuments` 才能归零。
- 人工验收：重新同步包含上述对象的知识库，打开范围根目录 `_export-report.json`，确认三种非文本扩展名只出现在 `excludedDocuments`，`.xlsx` 不得被排除；再运行 RAG 快照 smoke。预期 `sourceExclusions=19` 且 `coverageFailures` 仅保留尚未修复的真实失败。失败时保留 Job 文档状态、报告内容、文档名/扩展名和导出日志；不要手工改报告绕过闸门。
- 兼容性与限制：没有新依赖、配置、HTTP 接口、数据库迁移或真实钉钉写操作，也没有修改用户的 `application.yml`。排除集合目前是代码中的明确产品策略；未来增加格式支持时必须先修改策略和导出实现，再用新快照验证，不能只在 RAG 端忽略失败。

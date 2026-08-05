# 钉钉文档导出模块说明

本文档用于说明当前项目中钉钉知识库导出模块的代码结构、功能边界和执行流程。它面向开发和维护人员，不是需求 spec，也不是实施 plan。

## 模块目标

钉钉导出模块负责把指定钉钉知识库路径下的文档导出到本地目录，输出形态为 Markdown 文档目录：

```text
outputDirectory/
  目录A/
    文档A/
      README.md
      manifest.json
      assets/
      attachments/
      references/
    表格A/
      README.md
      表格A.xlsx
```

`assets/`、`attachments/`、`references/` 只会在对应内容存在时生成；顶层 Excel、PDF、压缩包等非 Markdown 文件直接放在自己的文档目录下。

当前实现支持：

- 手动创建异步导出任务。
- 通过 `wikiPath` 定位钉钉知识库和目录。
- 递归或非递归收集目录下文档。
- 每个文档独立落库、调度、导出、下载和写入。
- Markdown 图片本地化到 `assets/`。
- Markdown 内引用的钉钉文档递归导出到 `references/`。
- Markdown 内具有明确文件扩展名、且通过远程下载安全校验的 HTTPS 链接作为附件下载到 `attachments/`。
- 顶层文档会先按文件扩展名判断导出类型，例如 Excel 直接导出为 `xlsx`，钉钉 AI 表格 `.axls` 也会导出为 `.xlsx`，不会先尝试 Markdown，并且文件直接放在文档目录下。
- 根据远端更新时间/版本和本地文件存在情况跳过未变化文档。
- 文档更新时覆盖原有本地导出内容，不再按 `jobId` 新建重复目录。
- 导出链路具备 HTTP 超时、文档级超时、Job 级超时、有限重试和快速失败能力，避免单个文档让任务长期卡在 `RUNNING`。

## 代码分层

```text
com.example.dataplatform.dingtalk
  controller       对外 REST API
  service          对 Controller 暴露的服务接口
  service.impl     导出编排、路径解析、文档收集、调度、执行、增量判断
  client           钉钉 OpenAPI 客户端边界
  client.response  钉钉远程返回模型
  mapper           MyBatis Mapper
  domain
    dto            API 请求对象
    vo             API 响应对象
    entity         数据库实体
    enums          任务状态枚举
    internal       模块内部传递模型

com.example.dataplatform.component
  document         DOCX 图片提取、Markdown 图片引用本地化
  file             本地导出目录和文件写入

com.example.dataplatform.config
  DingtalkExportConfig       导出线程池配置
  DingtalkExportProperties   钉钉导出配置项
```

## 核心流程

```mermaid
flowchart TD
    A["POST /api/dingtalk/markdown-exports"] --> B["DingtalkMarkdownExportController"]
    B --> C["DingtalkMarkdownExportServiceImpl.create"]
    C --> D["创建 dingtalk_export_job"]
    C --> E["dingtalkJobExecutor 异步执行 runJob"]

    E --> F["WikiPathParser 解析 wikiPath"]
    F --> G["DingtalkWikiPathResolver 定位知识库目录"]
    G --> H["DingtalkDocumentCollector 收集文档"]
    H --> I["DingtalkDocumentIncrementalPlanner 生成导出计划"]
    I --> J["分批写入 dingtalk_export_document"]
    J --> K["DingtalkDocumentTaskScheduler 调度 PENDING 文档"]

    K --> L["dingtalkDocumentExecutor 并发执行"]
    L --> M["DingtalkDocumentExportWorker"]
    M --> N["钉钉 markdown 导出和下载"]
    M --> O["钉钉 docx 导出和下载"]
    O --> P["DocxImageExtractor 提取图片"]
    N --> Q["MarkdownImageLocalizer 改写图片引用"]
    Q --> R["导出引用文档和附件"]
    R --> S["LocalExportWriter 写入本地目录"]

    S --> T["更新 dingtalk_export_document"]
    T --> U["DingtalkExportProgressService 刷新 job 进度"]
    K --> V["清理超时残留的活跃文档"]
    V --> W["所有文档结束后汇总 job 状态"]
    W --> X["成功文档更新 dingtalk_document_sync_state"]
```

## 对外 API

### 创建导出任务

```http
POST /api/dingtalk/markdown-exports
```

请求体：

```json
{
  "wikiPath": "知识库名称/目录A/目录B",
  "includeSubfolders": true,
  "outputDirectory": "C:/Users/Administrator/Desktop/output"
}
```

说明：

- `operatorId` 当前从配置 `dingtalk.export.operator-id` 读取。
- `outputDirectory` 是稳定输出根目录，系统不会再自动创建 `exp_...` 子目录。
- 接口立即返回 `jobId` 和初始状态，实际导出在后台线程执行。

响应体：

```json
{
  "jobId": "exp_20260729170000_ab12cd",
  "status": "PENDING"
}
```

### 查询任务状态

```http
GET /api/dingtalk/markdown-exports/{jobId}
```

返回任务状态、文档总数、成功数、失败数、待执行数、运行中数和输出目录。

## 关键组件

### API 层

- `DingtalkMarkdownExportController`

提供创建任务和查询任务两个接口。Controller 不处理钉钉远程调用，也不处理文件写入，只把请求交给服务层。

### 任务编排

- `DingtalkMarkdownExportServiceImpl`

负责完整导出任务生命周期：

- 生成 `jobId`。
- 校验并解析本地输出根目录。
- 创建 `dingtalk_export_job`。
- 使用 `dingtalkJobExecutor` 异步执行后台任务。
- 调用路径定位、文档收集、增量计划、文档任务落库和调度。
- 调度结束后按 Job 超时时间清理仍停留在 `PENDING` 或 `RUNNING` 的文档任务。
- 文档执行完成后汇总 job 状态。
- 成功文档回写 `dingtalk_document_sync_state`。

文档任务落库按 500 条一批执行，避免大目录导出时生成超大 SQL。

### 路径解析和目录定位

- `WikiPathParser`

把用户传入的 `wikiPath` 拆成：

```text
workspaceName = 第一段
folderPath = 后续路径段
```

- `DingtalkWikiPathResolver`

使用钉钉 API 先匹配知识库，再从根节点开始逐级匹配目录节点。

### 文档收集

- `DingtalkDocumentCollector`

从目标目录读取子节点，处理分页。如果 `includeSubfolders=true`，递归进入子目录。每个文件节点会转换成 `CollectedDingtalkDocument`，保留：

- `dentryUuid`
- 文档名称
- 相对路径
- 远端更新时间
- 远端版本

### 增量判断

- `DingtalkDocumentIncrementalPlanner`

根据 `dingtalk_document_sync_state` 生成每个文档的导出计划：

- 没有同步状态：`PENDING`，需要导出。
- 远端版本或更新时间变化：`PENDING`，需要导出。
- 远端未变化，但本地 `localPath/README.md` 不存在：`PENDING`，用于修复本地缺失文件。
- 远端未变化，且本地 `README.md` 存在：`SKIPPED`，不进入下载调度。

如果同步状态里已有 `localPath`，导出计划会携带这个路径。后续文档更新时会原地覆盖，不会重新生成一份。

### 文档调度和进度统计

- `DingtalkDocumentTaskScheduler`

只查询当前 job 下 `PENDING` 文档，提交给 `dingtalkDocumentExecutor` 并发处理。每个文档进入 `RUNNING` 和终态后都会刷新一次进度。

调度器对单文档执行包了一层超时保护：

- 默认单文档超时时间为 `document-timeout-seconds=600`。
- 文档执行超过超时时间后，文档状态会落为 `FAILED`。
- 超时错误码为 `DINGTALK_EXPORT_TIMEOUT`。
- 超时失败会立即刷新 job 进度，避免查询接口一直看到 `running_docs > 0`。
- 如果底层 worker 后续才返回结果，调度器不会让迟到结果覆盖已经写入的超时终态。

- `DingtalkExportProgressService`

以 `dingtalk_export_document` 为事实来源，按 `status` 聚合数量后回写到 `dingtalk_export_job`：

- `pending_docs`
- `running_docs`
- `exported_docs`
- `failed_docs`
- `total_docs`

### 单文档导出执行

- `DingtalkDocumentExportWorker`

负责单个文档的远程导出和本地落盘：

1. 确定本地文档目录。
   - 如果文档已有 `localPath`，优先使用旧路径。
   - 否则按 `outputDirectory + sourcePathJson` 计算稳定路径。
2. 调用 `LocalExportWriter.prepareDocumentDirectory` 清理旧生成内容。
3. 先按文件扩展名判断是否为非 Markdown 类型。
   - `.xlsx`、`.xls`、`.csv` 等表格文件直接按对应格式导出，钉钉 AI 表格 `.axls` 按 `xlsx` 导出。
   - `.pdf`、`.pptx`、`.zip`、`.rar` 等文件直接按对应格式导出。
   - 无明确附件扩展名的文档继续走 Markdown 导出链路。
4. 非 Markdown 顶层文件会直接下载到当前文档目录，并生成一个指向该文件的 `README.md`。
5. Markdown 文档会导出 Markdown。
6. Markdown 文档会再导出 DOCX 并提取图片。
7. 改写 Markdown 图片引用到 `assets/`。
8. 处理 Markdown 内引用的钉钉文档和附件。
9. 写入 `README.md` 和 `manifest.json`。
10. 更新文档状态为 `SUCCESS` 或 `FAILED`。

Worker 的错误处理策略：

- 默认最多重试 `export-max-retry-count=2` 次。
- 重试延迟从 `retry-initial-delay-seconds=3` 秒开始，指数退避，最大不超过 `retry-max-delay-seconds=30` 秒。
- 只重试临时性错误，例如下载超时、下载失败、连接异常、导出任务轮询超时等。
- 不支持的导出格式、权限问题、资源不存在、明确的 `unsupported` / `invalidParameter` 错误不会重试。
- `.able`、`.amind`、`.dlink` 这类当前钉钉导出 API 不支持的顶层文件会快速失败，不再提交导出任务。
- 文档失败时会写入 `error_code`、`error_message`、`retry_count`、`max_retry_count` 和 `finished_at`。

Markdown 内链接处理规则：

- 指向钉钉文档的链接会优先作为引用文档递归导出到 `references/`，并把原链接改写为本地 `README.md`。
- 普通网页 URL、纯 IP 页面地址和没有受支持附件扩展名的链接保留原样，不作为附件下载。`.com`、`.jsp`、`.json`、路径版本号等不会仅因为带点号就被当作文件。
- 指向普通文件的 HTTPS 链接只有在主机位于允许列表、DNS 结果均为公网地址且文件未超过大小限制时，才下载到当前文档目录的 `attachments/`。
- 附件下载失败或被安全策略拒绝时保留原链接，并将原因写入当前文档的 warnings，不令整篇文档失败。
- 如果钉钉文档链接无法按 Markdown 导出，但错误里提示“只能导出为某格式”，会按提示格式降级下载为附件。
- `attachments/` 只用于 Markdown 内容里被引用的附件；顶层 Excel、PDF、压缩包等文件不会放进 `attachments/`，而是直接放在自己的文档目录下。

### 本地文件写入

- `LocalExportWriter`

负责本地目录解析和写入。写入前只清理导出器生成的内容：

- `README.md`
- `manifest.json`
- `assets/`
- `attachments/`
- `references/`

不会删除整个文档目录，避免误删用户手工放入的其他文件。

### 钉钉客户端

- `DingtalkClient`
- `DingtalkHttpClient`

`DingtalkClient` 是服务层依赖的抽象接口，便于测试时替换为 fake client。

`DingtalkHttpClient` 负责真实钉钉 OpenAPI 调用：

- 获取并缓存 `accessToken`。
- 分页查询知识库。
- 分页查询节点。
- 提交导出任务。
- 查询导出任务状态。
- 下载导出文件。

所有下载，包括钉钉导出任务返回的下载地址，都统一经过 `SafeRemoteDownloadPolicy`：

- 只允许 HTTPS。
- 主机必须精确匹配 `allowed-download-hosts`。
- DNS 解析结果不得为回环、链路本地、私网、IPv6 ULA 或组播地址；校验后的地址由 Apache HttpClient 直接用于实际连接，避免校验后再次独立解析造成 DNS 重绑定窗口。
- 重定向最多 5 次，每一跳重新执行完整校验。
- 先校验 `Content-Length`，再对实际流式读取字节数计数；超限、重定向和错误响应会立即中断当前连接，不会为了复用连接而继续排空响应体，并删除 `.part` 文件。

HTTP 客户端使用配置化超时：

- `http-connect-timeout-seconds`：连接超时，默认 10 秒。
- `http-read-timeout-seconds`：响应和流式读取空闲超时，默认 120 秒，响应体中途停止发送也会终止下载并删除 `.part`。

节点元数据会兼容多个常见字段名读取更新时间和版本，例如 `updatedAt`、`modifiedTime`、`gmtModified`、`version`、`revision`。

## 数据库表

### dingtalk_export_job

记录一次导出任务。

核心字段：

- `job_id`：任务 ID，对外查询使用。
- `operator_id`：钉钉操作人。
- `wiki_path`：用户传入的知识库路径。
- `workspace_name`：解析出的知识库名称。
- `folder_path_json`：解析出的目录路径。
- `output_directory`：稳定输出根目录。
- `status`：任务状态。
- `total_docs`、`exported_docs`、`failed_docs`、`pending_docs`、`running_docs`：进度统计。
- `started_at`、`finished_at`：任务时间。

### dingtalk_export_document

记录某次 job 下的文档任务。

核心字段：

- `job_id`
- `dentry_uuid`
- `doc_name`
- `source_path_json`
- `local_path`
- `remote_updated_at`
- `remote_version`
- `status`
- `dingtalk_task_id`
- `error_code`
- `error_message`

同一个 job 内 `job_id + dentry_uuid` 唯一。

### dingtalk_document_sync_state

跨 job 的长期同步状态表，用于增量导出判断。

核心字段：

- `workspace_name`
- `dentry_uuid`
- `remote_updated_at`
- `remote_version`
- `local_path`
- `last_success_job_id`
- `last_exported_at`

`workspace_name + dentry_uuid` 唯一。文档导出成功后更新；文档失败时不覆盖旧同步状态。

## 状态流转

### Job 状态

```text
PENDING -> RUNNING -> SUCCESS
                   -> PARTIAL_SUCCESS
                   -> FAILED
```

判断规则：

- 没有失败文档：`SUCCESS`。
- 有成功也有失败：`PARTIAL_SUCCESS`。
- 没有成功文档且存在失败：`FAILED`。
- Job 收尾前会把超过 `job-timeout-seconds` 的活跃文档标记为失败，再重新统计最终状态。

### Document 状态

```text
PENDING -> RUNNING -> SUCCESS
                   -> FAILED

SKIPPED
```

`SKIPPED` 表示增量判断认为文档无需重新导出。调度器只处理 `PENDING` 文档。

## 本地输出规则

当前本地输出根目录就是请求里的 `outputDirectory`，不再拼接 `jobId`。

示例：

```text
wikiPath = 知识库/产品资料/V1
outputDirectory = C:/exports/dingtalk
```

输出路径：

```text
C:/exports/dingtalk/
  产品资料/
    V1/
      文档A/
        README.md
        manifest.json
        assets/
```

更新策略：

- 未变化且本地文件存在：跳过。
- 未变化但本地文件缺失：重新导出。
- 远端变化且有旧 `localPath`：在旧目录原地覆盖。
- 远端变化但没有旧 `localPath`：按稳定路径写入。
- 顶层文件有明确非 Markdown 扩展名时：直接按扩展名对应格式导出，文件放在当前文档目录，并生成 README 链接。
- 顶层文件没有明确扩展名但钉钉返回“只能导出为某格式”的提示时：按提示格式降级导出，文件放在当前文档目录。

## 配置项

配置前缀：`dingtalk.export`

常用配置：

```yaml
dingtalk:
  export:
    app-key: ${DINGTALK_APP_KEY}
    app-secret: ${DINGTALK_APP_SECRET}
    operator-id: ${DINGTALK_OPERATOR_ID}
    job-concurrency: ${DINGTALK_JOB_CONCURRENCY:2}
    export-concurrency: ${DINGTALK_EXPORT_CONCURRENCY:3}
    export-poll-interval-seconds: ${DINGTALK_EXPORT_POLL_INTERVAL_SECONDS:2}
    export-poll-timeout-seconds: ${DINGTALK_EXPORT_POLL_TIMEOUT_SECONDS:300}
    http-connect-timeout-seconds: ${DINGTALK_HTTP_CONNECT_TIMEOUT_SECONDS:10}
    http-read-timeout-seconds: ${DINGTALK_HTTP_READ_TIMEOUT_SECONDS:120}
    export-max-retry-count: ${DINGTALK_EXPORT_MAX_RETRY_COUNT:2}
    retry-initial-delay-seconds: ${DINGTALK_RETRY_INITIAL_DELAY_SECONDS:3}
    retry-max-delay-seconds: ${DINGTALK_RETRY_MAX_DELAY_SECONDS:30}
    document-timeout-seconds: ${DINGTALK_DOCUMENT_TIMEOUT_SECONDS:600}
    job-timeout-seconds: ${DINGTALK_JOB_TIMEOUT_SECONDS:7200}
    allowed-download-hosts: ${DINGTALK_ALLOWED_DOWNLOAD_HOSTS:}
    max-attachment-size-bytes: ${DINGTALK_MAX_ATTACHMENT_SIZE_BYTES:104857600}
```

部署要求：

- `DINGTALK_APP_KEY`、`DINGTALK_APP_SECRET` 必须通过环境变量或部署密钥系统提供；任一为空时应用启动失败。
- `DINGTALK_OPERATOR_ID` 通过环境变量提供，在创建导出任务时校验。
- `DINGTALK_ALLOWED_DOWNLOAD_HOSTS` 是英文逗号分隔的精确主机名列表，例如 `download-a.example.com,download-b.example.com`，不要填写协议、路径或通配符。
- 允许列表默认为空，此时所有远程文件下载都会被拒绝，包括钉钉导出任务返回的文件地址。部署前应根据钉钉实际返回的下载域名配置，并把重定向链上的域名一并加入。
- `DINGTALK_MAX_ATTACHMENT_SIZE_BYTES` 默认 `104857600`，即 100 MiB。
- 仓库历史中曾出现过的钉钉凭证不能继续使用，管理员必须在钉钉开放平台撤销并轮换，新凭证不得写入 Git。

线程池：

- `dingtalkJobExecutor`：导出任务编排线程池。
- `dingtalkDocumentExecutor`：单文档导出线程池。

可靠性相关配置：

- `export-poll-timeout-seconds`：单个钉钉远程导出任务轮询等待上限。
- `http-connect-timeout-seconds` / `http-read-timeout-seconds`：真实 HTTP 请求的连接和读取上限。
- `document-timeout-seconds`：本地单文档任务整体执行上限。
- `job-timeout-seconds`：Job 收尾时判断活跃文档是否已经过期的阈值。
- `export-max-retry-count`、`retry-initial-delay-seconds`、`retry-max-delay-seconds`：单文档导出重试次数和退避时间。

## Flyway 迁移

迁移脚本：

- `V1__create_dingtalk_export_tables.sql`
  - 创建 `dingtalk_export_job`
  - 创建 `dingtalk_export_document`

- `V2__create_dingtalk_document_sync_state.sql`
  - 给 `dingtalk_export_document` 增加远端更新时间和版本字段
  - 创建 `dingtalk_document_sync_state`

注意：

- 不要只删除 `flyway_schema_history` 而保留业务表。
- 如果 Flyway history 被删但业务表还在，Flyway 会误以为迁移没执行过，重新执行建表脚本后失败。
- 开发环境要重置数据库时，应整体重建库，或保证业务表和 Flyway history 一起保持一致。

## 测试覆盖

当前测试覆盖了以下方向：

- API Controller。
- 请求参数校验。
- wikiPath 解析。
- 知识库和目录定位。
- 文档收集。
- 导出任务编排。
- 文档任务分批落库。
- 执行器拆分。
- 实时进度统计。
- HTTP 下载超时。
- 下载协议、主机允许列表、DNS 公网地址和逐跳重定向校验。
- 响应头和实际流式字节数两层附件大小限制。
- 普通网页 URL 不被误判为附件。
- 单文档执行超时。
- Job 超时残留任务清理。
- 临时性错误重试。
- 不支持类型快速失败。
- 增量同步判断。
- 本地已存在文件跳过和原地覆盖。
- Markdown 图片本地化。
- 引用文档导出。
- 附件下载。
- Mapper 和 Flyway 迁移。
- 大批量文档 smoke 测试。

常用验证命令：

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd test
```

显式运行容量 smoke 测试：

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dsmoke.enabled=true" "-Dsmoke.document-count=1000" "-Dtest=DingtalkExportCapacitySmokeTests" test
```

## 当前边界

当前模块还没有实现：

- 定时任务入口。
- 分布式 Worker。
- 消息队列。
- 单文档手动重试接口。
- 取消任务。
- WebSocket 进度推送。
- 搜索索引或向量化。
- 删除远端已不存在文档对应的本地文件。

这些能力可以在现有任务表、文档任务表和同步状态表之上继续扩展。

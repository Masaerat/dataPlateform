# 钉钉知识库手动导出 Markdown 设计

## 目标

建设数据中台的第一个可用钉钉文档采集模块。

第一阶段目标是手动触发一次导出：调用方提供一个钉钉知识库路径和一个本地导出目录，后端把路径下匹配到的钉钉文档一次性导出为本地 `Markdown + assets` 文件。

本设计暂不包含定时同步、搜索接口、向量索引、RAG 或管理后台。这些能力应在手动导出链路稳定后作为后续模块继续开发。

## 用户目标

调用方应该能够完成以下事情：

1. 提交一次手动导出请求。
2. 指定一个要导出的钉钉知识库路径。
3. 指定导出文件写入的本地目录。
4. 查询导出任务状态。
5. 导出完成后，在本地查看生成的 Markdown、图片资源和 manifest 文件。

## 推荐方案

采用异步导出任务模型，并在第一版就把“导出任务”和“文档任务”拆开。

Controller 创建导出任务后立即返回 `jobId`。后台服务先解析钉钉路径并收集文档，把每个待导出的文档落成独立文档任务；随后由文档任务调度层按并发限制逐个执行 DOCX 导出、下载、Markdown 转换和本地写入。

推荐这种架构，是因为钉钉文档导出本身包含分页、提交导出任务、轮询、下载和本地转换等多个远程步骤。如果让 HTTP 请求一直阻塞到所有文档导出完成，大目录、网络抖动和接口超时都会让链路不稳定。提前拆出文档任务，也能为后续大批量导出、失败重试、暂停恢复、限流和消息队列改造留下清晰扩展点。

## 备选方案

### 同步接口

接口阻塞到所有文档导出完成后再返回。

取舍：第一版实现更简单，但大目录、远程重试和接口超时风险较高。不推荐。

### 异步任务加 ZIP 下载

接口生成 zip 包，并提供下载地址。

取舍：适合浏览器下载场景，但当前目标是写入调用方指定的本地目录。ZIP 打包可以后续再加。

### 异步任务写入本地目录

接口把最终展开后的 Markdown 目录直接写入请求里的本地路径。

取舍：需要严格校验路径安全，但最贴合当前目标。第一阶段采用这个方案。

## 范围

本阶段包含：

- 手动触发导出 API。
- 基于钉钉应用凭证获取 `accessToken`。
- 解析钉钉知识库路径。
- 用路径第一段定位钉钉知识库。
- 用剩余路径逐级定位目标目录。
- 按递归或仅直属子节点方式收集文档。
- 提交并轮询钉钉 DOCX 导出任务。
- 下载 DOCX 文件。
- 将 DOCX 转换为 `README.md + assets/`。
- 将结果写入调用方指定的本地目录。
- 用 MySQL 持久化任务状态。
- 记录每个文档的导出状态和失败原因。
- 将每个待导出文档拆成独立文档任务。
- 通过本地线程池或任务执行器按配置并发处理文档任务。
- 对钉钉导出轮询做超时处理和错误记录。
- 覆盖路径解析、状态流转、本地输出、格式转换和失败处理的测试。

本阶段不包含：

- 定时同步。
- 增量变更判断。
- 搜索接口。
- 向量数据库或 RAG。
- 前端页面。
- 超出钉钉 `operatorId` 之外的多租户权限模型。
- 编辑或写入钉钉文档。
- 删除本地已导出的文件。
- 分布式任务调度。
- 消息队列。
- 多实例并发消费同一批文档任务。

## 系统流程

```mermaid
flowchart TD
    A["调用方"] --> B["手动导出 API"]
    B --> C["导出任务编排层"]
    C --> D["任务表 dingtalk_export_job"]
    C --> E["钉钉认证客户端"]
    E --> F["钉钉 OpenAPI"]

    C --> Q["知识库路径解析器"]
    Q --> G["知识库路径定位器"]
    G --> F
    G --> H["文档收集器"]
    H --> F
    H --> R["文档任务表 dingtalk_export_document"]

    R --> S["文档任务调度层"]
    S --> I["导出执行器池"]
    I --> J["DOCX 导出客户端"]
    J --> F
    I --> K["DOCX 下载器"]
    K --> F

    K --> L["格式转换管道"]
    L --> L1["DOCX 转 Markdown"]
    L --> L2["图片提取"]
    L --> L3["manifest 生成"]
    L --> M["本地输出写入器"]
    M --> N["调用方指定的本地目录"]

    I --> O["失败记录与限流"]
    O --> R
    L --> O
    M --> O
    C --> P["任务状态 API"]
    A --> P
```

## 可扩展架构原则

第一版要能快速落地，但边界必须按后续批量导出设计。

### 任务和文档任务分离

`dingtalk_export_job` 表示一次用户触发的导出任务，`dingtalk_export_document` 表示该任务下的一个文档导出单元。

这种拆分保证后续导出很多文档时，每个文档都有独立状态、失败原因、重试次数和本地输出路径。整体任务不再依赖一个超长内存循环，也方便后续做单文档重试、断点续跑和失败明细展示。

### 先发现文档，再处理文档

任务启动后分两阶段执行：

1. 发现阶段：解析 `wikiPath`，定位目标目录，递归或非递归收集文档，并把文档任务写入数据库。
2. 执行阶段：调度文档任务，按并发限制逐个完成 DOCX 导出、下载、转换和写入。

第一版可以在一个后台线程里连续执行这两个阶段，但代码边界要分开。后续如果接入消息队列或分布式 Worker，只替换执行阶段。

### 执行器可替换

文档任务调度层只关心“拿到待处理文档任务并交给执行器”，不关心执行器底层是本地线程池、定时扫描数据库，还是消息队列消费者。

第一版使用本地线程池即可。后续大批量导出时，可以替换为：

- 数据库轮询 Worker。
- Redis Stream / RabbitMQ / Kafka。
- 多实例消费者。

### 转换流程管道化

DOCX 下载、Markdown 转换、图片提取、manifest 生成、本地写入要分成清晰步骤。

第一版只实现 DOCX 到 Markdown，但接口边界要允许后续新增：

- 保留原始 DOCX。
- 导出 HTML。
- 导出 PDF。
- 写入对象存储。
- 接入后续全文索引或向量索引。

## 最小可实现版本

第一版只实现单机最小闭环，不引入消息队列和分布式调度。

### 第一版必须实现

- 手动创建导出任务。
- 根据 `wikiPath` 定位钉钉知识库目录。
- 收集目标路径下的文档。
- 将收集到的文档写入 `dingtalk_export_document`。
- 使用本地线程池按配置并发处理文档任务。
- 每个文档独立完成 DOCX 导出、轮询、下载、转换和本地写入。
- 每个文档独立记录状态和失败原因。
- 汇总任务状态为 `SUCCESS`、`PARTIAL_SUCCESS` 或 `FAILED`。
- 查询任务状态时返回任务级统计数据。

### 第一版暂不实现

- 暂停、恢复任务。
- 取消任务。
- 单独重试某个失败文档。
- 分布式锁。
- 消息队列。
- 多节点部署下的任务抢占。
- 导出进度 WebSocket 推送。

这些能力后续可以基于当前任务表和文档任务表继续堆叠。

## 小模块

### 手动导出 API

职责：

- 校验请求字段。
- 创建导出任务。
- 返回 `jobId` 和初始状态。
- 提供任务状态查询接口。

该模块不直接调用钉钉，也不处理文档转换逻辑。

### 导出任务服务

职责：

- 管理完整任务生命周期。
- 推动任务状态在 `PENDING`、`RUNNING`、`SUCCESS`、`PARTIAL_SUCCESS`、`FAILED` 之间流转。
- 协调路径定位、文档收集、文档任务调度和本地输出。
- 记录任务级统计数据。

### 钉钉认证客户端

职责：

- 从服务端配置或环境变量读取 `appKey` 和 `appSecret`。
- 获取钉钉 `accessToken`。
- 在 token 过期前缓存并复用。
- 将鉴权失败转换为 `DINGTALK_AUTH_FAILED`。

### 知识库路径解析器

职责：

- 接收完整钉钉知识库路径字符串。
- 统一路径分隔符。
- 将第一段解析为 `workspaceName`。
- 将剩余路径解析为 `folderPath`。
- 拒绝空路径、歧义路径和类似路径穿越的输入。

示例：

```text
软件部_AI应用/AI应用/06_项目管理/AI代码审查平台/版本资料/V1.4
```

解析为：

```text
workspaceName = 软件部_AI应用
folderPath = AI应用 / 06_项目管理 / AI代码审查平台 / 版本资料 / V1.4
```

### 知识库路径定位器

职责：

- 使用 `operatorId` 获取钉钉知识库列表。
- 按 `workspaceName` 匹配目标知识库。
- 从 `rootNodeId` 开始，按 `folderPath` 逐段定位目录节点。
- 返回目标目录节点。

如果 `folderPath` 为空，目标节点就是知识库根节点。

### 文档收集器

职责：

- 查询目标目录下的子节点。
- 处理 `nextToken` 分页。
- 收集文档节点。
- 只有 `includeSubfolders=true` 时才递归子目录。
- 保留文档相对路径，用于后续本地目录输出。
- 将收集到的文档写入 `dingtalk_export_document`，状态为 `PENDING`。

### 文档任务调度层

职责：

- 查询当前导出任务下的待处理文档任务。
- 按 `DINGTALK_EXPORT_CONCURRENCY` 控制并发。
- 把每个文档任务交给导出执行器池。
- 汇总文档任务结果，更新导出任务统计和最终状态。

第一版调度层可以只在任务启动后执行一次批处理，不需要做常驻后台扫描。

### 文档导出工作器

职责：

- 对单个文档任务提交钉钉 DOCX 导出任务。
- 轮询导出任务，直到成功、失败或超时。
- 下载 DOCX 文件。
- 将单文档状态更新为 `RUNNING`、`SUCCESS` 或 `FAILED`。
- 记录钉钉导出任务 ID、失败错误码和失败原因。

### DOCX 转 Markdown 转换器

职责：

- 将每个下载到的 DOCX 转换成一个本地文档目录。
- 生成 `README.md`。
- 将图片提取到 `assets/`。
- 将 Markdown 图片引用改写为 `assets/image-01.png` 这类本地相对路径。
- 生成每个文档自己的 `manifest.json`。

第一版应支持常见段落、标题、表格和图片。暂不支持的 DOCX 结构应尽量降级为可读文本，并在 manifest 的 warnings 中记录。

### 本地输出写入器

职责：

- 校验请求传入的本地输出目录。
- 创建与钉钉知识库路径一致的确定性目录结构。
- 写入前清理文件夹名和文档名里的非法字符。
- 防止路径穿越。
- 写入 `README.md`、`assets/`、每个文档的 `manifest.json` 和全局 `manifest.json`。

## API 契约

### 创建手动导出任务

```http
POST /api/dingtalk/markdown-exports
```

请求体：

```json
{
  "operatorId": "IiSY5Biig631eySFZxh6EmLAiEiE",
  "wikiPath": "软件部_AI应用/AI应用/06_项目管理/AI代码审查平台/版本资料/V1.4",
  "includeSubfolders": true,
  "outputDirectory": "E:/exports/dingtalk"
}
```

规则：

- `operatorId` 必填。
- `wikiPath` 必填。
- `wikiPath` 第一段视为钉钉知识库名称。
- `wikiPath` 剩余部分视为知识库内部目录路径。
- 只有一段的 `wikiPath` 表示导出整个知识库。
- `includeSubfolders` 默认值为 `true`。
- `outputDirectory` 必填，且必须是后端进程可访问的本地文件系统路径。

响应体：

```json
{
  "jobId": "exp_20260728_001",
  "status": "PENDING"
}
```

### 查询任务状态

```http
GET /api/dingtalk/markdown-exports/{jobId}
```

响应体：

```json
{
  "jobId": "exp_20260728_001",
  "status": "SUCCESS",
  "wikiPath": "软件部_AI应用/AI应用/06_项目管理/AI代码审查平台/版本资料/V1.4",
  "workspaceName": "软件部_AI应用",
  "folderPath": ["AI应用", "06_项目管理", "AI代码审查平台", "版本资料", "V1.4"],
  "outputDirectory": "E:/exports/dingtalk",
  "totalDocs": 3,
  "exportedDocs": 3,
  "failedDocs": 0,
  "startedAt": "2026-07-28T15:00:00+08:00",
  "finishedAt": "2026-07-28T15:01:30+08:00",
  "message": "Export completed"
}
```

## 状态模型

### 导出任务状态

```text
PENDING          任务已创建，但尚未开始执行。
RUNNING          任务正在发现文档或处理文档任务。
SUCCESS          所有文档都成功导出并转换。
PARTIAL_SUCCESS  至少一个文档成功，同时至少一个文档失败。
FAILED           没有任何文档导出成功，或任务在文档处理开始前失败。
```

### 文档任务状态

```text
PENDING          文档已被发现，但尚未开始导出。
RUNNING          文档正在导出、下载、转换或写入。
SUCCESS          文档已成功生成本地 Markdown 目录。
FAILED           文档导出、下载、转换或写入失败。
SKIPPED          预留状态，后续做增量同步时表示无需导出。
```

## 本地输出结构

请求示例：

```text
workspaceName = 软件部_AI应用
folderPath = AI应用 / 06_项目管理 / AI代码审查平台 / 版本资料 / V1.4
outputDirectory = E:/exports/dingtalk
```

输出结构：

```text
E:/exports/dingtalk/
  AI应用/
    06_项目管理/
      AI代码审查平台/
        版本资料/
          V1.4/
            manifest.json
            文档A/
              README.md
              manifest.json
              assets/
                image-01.png
            文档B/
              README.md
              manifest.json
              assets/
```

如果名称包含非法路径字符，写入器应替换为安全字符，并在 manifest 中记录原始钉钉名称。

## 持久化

使用 MySQL 和 Flyway 迁移脚本持久化任务状态。

最少需要两张表。

### dingtalk_export_job

保存一次手动导出任务。

关键字段：

- `job_id`
- `operator_id`
- `wiki_path`
- `workspace_name`
- `folder_path_json`
- `include_subfolders`
- `output_directory`
- `status`
- `total_docs`
- `exported_docs`
- `failed_docs`
- `pending_docs`
- `running_docs`
- `message`
- `started_at`
- `finished_at`
- `created_at`
- `updated_at`

### dingtalk_export_document

保存每个被收集到的文档。

关键字段：

- `id`
- `job_id`
- `dentry_uuid`
- `doc_name`
- `source_path_json`
- `local_path`
- `status`
- `retry_count`
- `max_retry_count`
- `dingtalk_task_id`
- `error_code`
- `error_message`
- `started_at`
- `finished_at`
- `created_at`
- `updated_at`

## 错误处理

沿用项目已有的全局异常处理模式，并新增该模块自己的错误码。

预期错误码：

```text
DINGTALK_AUTH_FAILED
DINGTALK_WORKSPACE_NOT_FOUND
DINGTALK_NODE_NOT_FOUND
DINGTALK_PERMISSION_DENIED
DINGTALK_EXPORT_FAILED
DINGTALK_EXPORT_TIMEOUT
DINGTALK_DOWNLOAD_FAILED
DOCX_CONVERT_FAILED
LOCAL_OUTPUT_PATH_INVALID
LOCAL_OUTPUT_WRITE_FAILED
EXPORT_JOB_NOT_FOUND
```

文档收集开始前发生的任务级失败，应将任务状态标记为 `FAILED`。

文档收集完成后的单文档失败，不应中断整个任务。失败文档需要记录错误信息；只要至少一个文档成功，最终任务状态就是 `PARTIAL_SUCCESS`。

文档任务不能无限停留在 `RUNNING`。导出链路需要采用分层超时、有限重试和快速失败策略：

- HTTP 连接超时默认 `10s`，HTTP 读取超时默认 `120s`，覆盖钉钉 OpenAPI 请求、导出文件下载和 Markdown 内附件下载。
- 钉钉导出任务轮询超时默认 `300s`，超过后该文档以 `DINGTALK_EXPORT_TIMEOUT` 失败。
- 单文档总耗时超时默认 `600s`，超过后该文档以 `DINGTALK_EXPORT_TIMEOUT` 失败，并允许作业继续收口。
- Job 总耗时超时默认 `7200s`，超过后遗留的 `PENDING`/`RUNNING` 文档统一标记失败，Job 进入 `PARTIAL_SUCCESS` 或 `FAILED`。
- 可恢复错误自动重试，默认最多 `2` 次；重试间隔使用指数退避，默认初始 `3s`，最大 `30s`，并加入轻微抖动。
- 可恢复错误包括 HTTP 连接失败、读取超时、5xx、钉钉临时错误、限流和下载文件为空。
- 不可恢复错误快速失败，不重试，包括参数错误、权限不足、文档不存在、`invalidParameter.exportFormat.unsupported`，以及当前导出接口不支持的 `.able`、`.amind`、`.dlink`。

每次文档进入 `RUNNING` 后要立即落库；每次拿到钉钉 `taskId` 后也要立即落库，避免卡住时只有内存态。最终失败必须记录 `retry_count`、`max_retry_count`、`error_code`、`error_message` 和 `finished_at`。

## 配置

通过环境变量和 `application.yml` 默认值增加配置项：

```text
DINGTALK_APP_KEY
DINGTALK_APP_SECRET
DINGTALK_EXPORT_CONCURRENCY=3
DINGTALK_EXPORT_POLL_INTERVAL_SECONDS=2
DINGTALK_EXPORT_POLL_TIMEOUT_SECONDS=300
DINGTALK_EXPORT_MAX_RETRY_COUNT=0
DINGTALK_TEMP_DIRECTORY
```

密钥只能放在服务端配置中，不能从 API 请求体传入。

## 安全与路径约束

- 使用 `outputDirectory` 前必须先规范化路径。
- 必须拒绝 `../` 这类相对路径穿越输入。
- 文档名和文件夹名写入本地前必须做非法字符清理。
- 后端进程只能写入规范化后的请求输出目录下。
- 同一个导出目录下的同一批文档应落到同一棵稳定目录树里，不再按 `jobId` 创建任务子目录。
- 本地覆盖只允许覆盖导出器自己生成的文件和目录，不能清空整个用户指定输出目录。

## 测试计划

单元测试：

- 请求参数校验。
- 钉钉知识库路径解析。
- 知识库名称匹配。
- 目录路径逐段定位。
- 知识库列表和节点列表分页处理。
- 递归和非递归文档收集。
- 任务状态流转规则。
- 文档任务状态流转规则。
- 文档任务调度并发限制。
- 本地路径清理。
- DOCX 图片提取和 Markdown 本地图片引用改写。

使用模拟钉钉客户端的集成风格测试：

- 完整导出包含多个文档的目录。
- 只有一段的 `wikiPath` 导出整个知识库根目录。
- `includeSubfolders=false` 时只导出直属文档。
- 知识库不存在时返回 `DINGTALK_WORKSPACE_NOT_FOUND`。
- 目录路径中某一段不存在时返回 `DINGTALK_NODE_NOT_FOUND`。
- 某个文档导出失败时，整体任务结果为 `PARTIAL_SUCCESS`。
- DOCX 转换失败时记录对应文档失败。
- 本地输出路径非法时任务明确失败。
- 多文档导出时每个文档都有独立任务记录。
- 并发配置为 `3` 时，同时运行的文档任务不超过 3 个。

人工验收：

- 用真实钉钉知识库路径提交一次手动导出请求。
- 确认本地生成了导出目录。
- 确认每个成功文档都有 `README.md`。
- 确认图片都落在本地 `assets/` 目录下。
- 确认 Markdown 图片不再指向钉钉 `/core/api/resources/img/...`。
- 确认全局和单文档 manifest 能说明成功和失败结果。

## 当前项目实现约束

遵循当前 SpringMVC 包结构约定：

```text
controller
service
service.impl
mapper
entity
dto
vo
enums
util
config
```

使用 MyBatis Mapper 做持久化，使用 Flyway 做数据库迁移。

钉钉远程调用必须封装为独立客户端抽象，方便 Service 测试时模拟远程 API 行为，避免测试依赖真实钉钉。

DOCX 转 Markdown 必须放在独立接口后面，方便后续增强转换质量时不影响导出编排逻辑。

## 已定默认决策

为保证后续可以直接进入实现计划，本设计固定以下默认决策：

- 导出任务采用异步执行。
- 导出任务和文档任务分离。
- 第一版使用本地线程池执行文档任务。
- 输出形式为展开后的本地 Markdown 目录，不是 zip。
- 直接使用调用方提供的 `outputDirectory` 作为稳定输出根目录，`jobId` 只用于任务追踪，不参与本地路径。
- 钉钉源导出格式只使用 DOCX。
- 默认文档导出并发数为 `3`。
- 文档任务支持有限自动重试；不可恢复错误快速失败；任何 HTTP、文档或 Job 超时都必须落为失败终态，不能让服务一直卡住。
## 2026-07-29 架构补充：执行器拆分与实时进度统计

本次增量优化保持单机异步导出模型不变，但把执行资源拆成两个本地执行器：

- `dingtalkJobExecutor` 只负责导出作业编排，也就是创建后台 job 后执行路径解析、文档发现、文档任务落库和最终汇总。
- `dingtalkDocumentExecutor` 只负责单文档导出任务，也就是 DOCX 导出、下载、转换和本地写入。

这样可以避免多个导出作业占满同一个线程池后，又等待同池里的文档任务执行，导致文档任务无法及时获得线程。第一版新增 `DINGTALK_JOB_CONCURRENCY=2` 作为作业编排并发默认值，原有 `DINGTALK_EXPORT_CONCURRENCY=3` 继续表示文档导出并发。

实时进度统计以 `dingtalk_export_document` 为事实来源。每次文档任务状态发生变化后，调度层都要触发一次进度刷新：先按 `job_id` 对文档状态 `GROUP BY status` 聚合，再更新 `dingtalk_export_job` 的 `pending_docs`、`running_docs`、`exported_docs`、`failed_docs` 和 `total_docs`。最终任务状态仍由作业编排层在所有文档任务结束后判断并写入 `SUCCESS`、`PARTIAL_SUCCESS` 或 `FAILED`。

本次测试要求补充：

- 配置测试确认 `dingtalkJobExecutor` 与 `dingtalkDocumentExecutor` 是两个不同 bean，且分别读取 `jobConcurrency` 和 `exportConcurrency`。
- Mapper 测试确认可以按文档状态聚合计数。
- 进度刷新服务测试确认 job 计数字段来自文档状态聚合。
- 文档任务调度测试确认文档进入 `RUNNING` 和进入终态后都会刷新作业进度。

## 2026-07-29 容量补充：文档任务分批落库

单次导出发现大量文档时，文档任务落库不得再生成一条包含全部文档的超大 `INSERT`。实现应按固定小批次插入 `dingtalk_export_document`，当前默认批次为 500 条。

分批落库只改变数据库写入方式，不改变业务语义：

- 文档发现结果仍然先形成完整集合。
- `total_docs` 和 `pending_docs` 仍然按完整集合数量写入。
- 所有文档任务批次全部落库成功后，才启动文档导出调度。
- 任一批次落库失败时，作业应进入失败处理，不启动半批导出。

## 2026-07-29 架构补充：增量同步

定时抓取目录时不得默认全量删除再重新下载。系统需要保存一份跨 job 的文档同步状态，用它判断本次扫描到的远端文档是否需要重新导出。

第一版增量同步采用“远端元数据优先”的策略：

1. 钉钉节点模型扩展 `remoteUpdatedAt` 和 `remoteVersion`。如果真实接口返回字段名不同，HTTP 客户端应兼容常见字段，例如 `updatedAt`、`modifiedTime`、`gmtModified`、`version`、`revision`。
2. 新增长期状态表 `dingtalk_document_sync_state`，按 `workspace_name + dentry_uuid` 唯一保存每个文档上次成功导出的远端版本、远端更新时间、本地路径和最近成功 job。
3. 每次扫描目录后生成导出计划：
   - `NEW`：本地没有同步状态，创建 `PENDING` 文档任务。
   - `UPDATED`：远端版本或更新时间和本地状态不同，创建 `PENDING` 文档任务。
   - `UNCHANGED`：远端版本和更新时间未变化，创建 `SKIPPED` 文档任务，不进入下载调度。
   - `MISSING_REMOTE`：上次存在但本次扫描不到，第一版只记录为后续能力，不删除本地文件。
4. 文档导出成功后更新 `dingtalk_document_sync_state`；文档失败时保留旧同步状态，避免一次失败覆盖可用的历史结果。

第一版不做本地文件删除。远端消失、权限变化或分页异常都可能造成误判，因此删除策略必须后续通过显式配置启用。

## 2026-07-29 行为补充：本地已导出文件复用与原地更新

增量同步不能只判断远端版本和更新时间，还必须校验本地导出结果是否仍然存在。否则数据库记录显示未变化，但本地 `README.md`、图片或附件被人为删除时，系统会错误跳过，导致调用方拿不到实际文件。

第一版本地复用策略如下：

1. 如果存在 `dingtalk_document_sync_state`，且远端版本、远端更新时间均未变化，并且 `local_path/README.md` 存在，则本次文档任务标记为 `SKIPPED`，不再调用钉钉导出和下载接口。
2. 如果存在同步状态但 `local_path/README.md` 不存在，即使远端元数据未变化，也必须重新导出，用于修复本地缺失文件。
3. 如果远端元数据变化，且同步状态里保存了 `local_path`，本次导出继续写入同一个本地目录，而不是在新的 job 目录下再生成一份重复文件。
4. 如果没有同步状态，本次导出也按 `outputDirectory + 文档相对路径` 计算稳定目录，不再生成 `exp_...` 目录；导出成功后写入同步状态。
5. 原地更新前只清理导出器自己生成的内容：`README.md`、`manifest.json`、`assets/`、`attachments/`、`references/`。不清理整个文档目录，避免误删调用方手工放入的其他文件。
6. 对于升级到增量同步前已经导出的历史目录，如果数据库里没有对应同步状态，后续同一路径导出会覆盖同名稳定目录并建立同步状态；之后相同文档会按上述规则跳过或原地更新。

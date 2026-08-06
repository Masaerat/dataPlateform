# 文档交付模块开发者文档

> 面向第一次接手项目的开发者。本文只展开“文档交付”内部实现；Wiki 发现、单文档导出、转换、缓存和远程下载安全见 [钉钉文档导出模块](01-dingtalk-export.md)。

## 1. 先用一句话讲明白

这个模块让一个经过授权的外部系统用稳定接口申请文档包、查看进度并下载 ZIP，同时保证它看不到其他客户端的数据、不能访问未授权 Wiki，也不会因网络重试重复创建昂贵任务。

## 2. 它在整个项目中的位置

```text
外部系统 -> [文档交付模块：鉴权/授权/幂等/编排] -> 钉钉导出模块 -> [文档交付模块：打包/有效期/下载] -> ZIP
```

文档交付是外部调用方应该使用的主入口。它先校验 `X-Client-Id`、`X-Api-Key`、`Idempotency-Key` 和 Wiki 路径授权，再异步调用钉钉导出模块。导出结束后，它只选择 `SUCCESS` 和 `SKIPPED` 文档打包；ZIP 成功发布后才返回下载地址。

模块跨越导出前后两个阶段，但不进入导出模块内部处理文档格式。它依赖稳定契约：提交导出请求、轮询导出 Job、按 `export_job_id` 查询可打包文档和缓存路径。

## 3. 职责和边界

### 3.1 负责什么

- 对 `/api/document-deliveries` 下的所有请求执行客户端身份认证。
- 判断客户端是否启用，以及请求 Wiki 路径是否命中其允许前缀。
- 校验 `Idempotency-Key`，复用相同请求，拒绝相同 Key 的不同请求。
- 创建、查询并按客户端隔离 `DocumentDeliveryJob`。
- 解析来源路径，调用钉钉导出模块并等待终态。
- 从已发布文档缓存生成路径安全、大小受限的 ZIP。
- 在 ZIP 内写入 `_failed-documents.json`，保留部分失败诊断。
- 控制包的有效期、下载状态和定时清理。
- 应用启动时把超过阈值的陈旧非终态任务标为中断失败。

### 3.2 不负责什么

- 不实现钉钉工作区分页、单文档导出、Markdown 转换、附件下载和缓存发布。
- 不管理 API Key 的创建、轮换或管理后台；当前客户端数据通过数据库运维准备。
- 不自动续跑中断任务，也不提供取消、暂停或重试接口。
- 不把 ZIP 放到对象存储，不生成临时签名 URL。
- 不支持 `DINGTALK_WIKI` 以外来源，也不支持 `USE_CACHE` 和 `FORCE_REFRESH`。

### 3.3 输入与输出

| 来源/调用方 | 输入 | 前置条件 | 输出 | 接收方 |
| --- | --- | --- | --- | --- |
| 外部系统 | 三个请求头、Wiki 路径、递归和刷新策略 | 客户端存在、启用且路径获授权 | `deliveryId`、状态、最终 ZIP | 同一客户端 |
| `ClientAuthenticationFilter` | Client ID 与明文 API Key | 客户端表已有 SHA-256 哈希 | `ClientRequestContext` 中的 Client ID | Controller/Service |
| `DocumentDeliveryServiceImpl` | 已鉴权请求与幂等 Key | MySQL、导出模块和受管目录可用 | Job 状态与包元数据 | 查询/下载接口 |
| 钉钉导出模块 | `jobId`、终态、计数和文档缓存记录 | 来源路径可解析 | 可打包文档列表 | `ZipDocumentPackageService` |

## 4. 使用的技术以及具体用法

| 技术、库或模式 | 解决的问题 | 为什么选择 | 实际位置和调用方式 | 关键配置 |
| --- | --- | --- | --- | --- |
| `OncePerRequestFilter` | 在 Controller 前统一鉴权 | 避免每个接口重复校验 | `ClientAuthenticationFilter` 只匹配交付 API 前缀 | Filter 注册顺序 |
| SHA-256 + 常量时间比较 | 数据库不保存明文 Key，并降低时序泄漏 | 当前无专用身份服务 | `ClientApiKeyVerifier` 哈希输入并用 `MessageDigest.isEqual` | 客户端表哈希 |
| 请求上下文 | Service 不从业务参数信任客户端 ID | 客户端身份由过滤器建立 | `ClientRequestContext` 在请求结束后清理 | 无外部配置 |
| 数据库唯一索引 | 并发重复请求只能成功插入一条 | 仅代码查询无法避免竞争 | `uk_delivery_client_idempotency` | `(client_id,idempotency_key)` |
| 请求指纹 | 区分“同一重试”和“错误复用 Key” | 幂等 Key 本身不描述请求 | `DocumentDeliveryRequestFingerprint` 对规范化字段做 SHA-256 | Key 规则 |
| 进程内交付线程池 | 创建请求返回 202，后台执行长流程 | 与当前单体规模匹配 | `documentDeliveryExecutor` 固定 2 线程 | 队列 1000 |
| ZIP 流式写入 + 原子发布 | 控制包大小并避免半成品下载 | 文件可逐项处理 | `.packages/<deliveryId>.zip.part` 完成后移动 | 包大小、输出目录 |
| 定时清理 | 到期包不永久占磁盘 | 当前使用本地文件 | `DocumentDeliveryCleanupScheduler` 固定延迟调用 Service | 保留期、清理间隔 |

“幂等”就是同一业务请求因为超时被重复发送，也只产生一个任务。这里的判定范围是单个客户端：不同客户端可以使用相同 Key，互不影响。

## 5. 代码地图

下表 Java 路径均相对于 `src/main/java/com/example/dataplatform/`，资源路径相对于 `src/main/resources/`。

| 代码位置 | 类型/符号 | 职责 | 谁调用它 | 它调用谁 |
| --- | --- | --- | --- | --- |
| `documentdelivery/controller/DocumentDeliveryController.java` | `create`、`get`、`download` | HTTP 契约、202/Location、ZIP 响应 | 外部系统 | `DocumentDeliveryService` |
| `config/DocumentDeliveryWebConfig.java` | Filter Bean/注册 | 注册交付鉴权过滤器 | Spring Boot | Filter、Verifier、Mapper |
| `documentdelivery/security/ClientAuthenticationFilter.java` | `doFilterInternal` | 读取请求头、查客户端、验证并建立上下文 | Servlet 容器 | Client Mapper、Verifier、Context |
| `documentdelivery/security/ClientApiKeyVerifier.java` | `matches` | SHA-256 和常量时间比较 | Filter | JDK `MessageDigest` |
| `documentdelivery/idempotency/DocumentDeliveryRequestFingerprint.java` | `fingerprint` | 规范化请求并生成 SHA-256 | Service | 请求 DTO |
| `documentdelivery/service/impl/DocumentDeliveryServiceImpl.java` | `create`、`runDelivery`、`get`、`download` | 授权、幂等、状态机、导出等待、打包和下载 | Controller | Mapper、导出 Service、路径解析、打包 Service |
| `documentdelivery/service/impl/DingtalkWikiDocumentPathResolveService.java` | `resolve` | 在创建导出前确认路径存在 | Delivery Service | 导出模块 Parser/Resolver |
| `documentdelivery/service/impl/ZipDocumentPackageService.java` | `packageExport` | 安全构造 ZIP 和失败报告 | Delivery Service | Entry Policy、文件系统、ObjectMapper |
| `documentdelivery/service/impl/SafeZipEntryNamePolicy.java` | `entryName` | 从来源路径生成安全唯一条目名 | ZIP Service | `SafePathUtil` |
| `documentdelivery/cleanup/*.java` | Scheduler/Service | 删除过期包和陈旧临时目录 | Spring Scheduler | Job Mapper、文件系统 |
| `documentdelivery/recovery/*.java` | Runner/Service | 启动时终结陈旧任务 | Spring ApplicationRunner | Job Mapper |
| `resources/mapper/DocumentDelivery*.xml` | SQL | 客户端、路径、Job 查询和更新 | MyBatis Mapper | MySQL |

## 6. 子模块详解

### 6.1 客户端鉴权与请求上下文

#### 解决什么问题

外部系统必须证明自己是谁，Service 才能按客户端查询授权路径和任务。客户端 ID 不能直接来自请求体，否则攻击者可以伪造另一个客户端。

#### 代码如何实现

1. `DocumentDeliveryWebConfig` 注册 `ClientAuthenticationFilter`。
2. Filter 的 `shouldNotFilter` 只让 `/api/document-deliveries` 及其子路径进入鉴权，底层钉钉导出 API不在范围内。
3. Filter 读取 `X-Client-Id` 和 `X-Api-Key`；缺失或空值返回统一 JSON 错误。
4. `DocumentDeliveryClientMapper.findByClientId` 查询客户端。不存在或 Key 不匹配返回 `401 DOCUMENT_DELIVERY_UNAUTHORIZED`；禁用返回 `403 DOCUMENT_DELIVERY_CLIENT_DISABLED`。
5. `ClientApiKeyVerifier` 对输入 Key 做 SHA-256，和数据库 64 位十六进制哈希常量时间比较。
6. 验证成功后，Filter 把 Client ID 写入 `ClientRequestContext`，继续过滤器链，并在 finally 中清理，防止线程复用泄漏身份。

#### 正常链路示例

请求头 `X-Client-Id=finance-system`、`X-Api-Key=<plain-key>` 到达 Filter。数据库找到启用客户端及对应哈希，验证成功，上下文保存 `finance-system`。Controller 不接收 Client ID 参数；Service 通过 `clientContext.requireClientId()` 获取可信身份。

#### 异常与边界

- 客户端不存在和 Key 错误使用相同未授权语义，避免泄露注册情况。
- `legacy` 客户端由迁移保留历史任务，但固定禁用且哈希不可用。
- 当前没有 Key 过期时间、轮换双 Key 或管理 API。

#### 如何验证

对应测试：`ClientAuthenticationFilterTests` 和 `DocumentDeliveryAuthenticationIntegrationTests`。覆盖缺头、未知客户端、错误 Key、禁用、合法请求、非交付路径跳过和上下文清理。

### 6.2 路径授权与来源解析

#### 解决什么问题

合法客户端也不能访问全部 Wiki。每个客户端只有一组允许路径前缀，且真正发起导出前还要确认路径在钉钉中存在。

#### 代码如何实现

1. `DocumentDeliveryServiceImpl.create` 先读取当前 Client ID。
2. `DocumentDeliveryClientPathMapper.findAllowedPathPrefixesByClientId` 返回该客户端全部前缀。
3. Service 规范化请求路径和授权前缀，只有完整路径等于前缀或位于其子路径下才允许；空授权列表拒绝全部请求。
4. 后台任务进入 `RESOLVING` 后，`DingtalkWikiDocumentPathResolveService` 复用导出模块的 `WikiPathParser` 和 `DingtalkWikiPathResolver` 验证工作区和目录。
5. 找不到工作区/目录时，交付层把底层错误映射为 `DOCUMENT_DELIVERY_PATH_NOT_FOUND`。

#### 正常链路示例

客户端授权前缀为 `研发知识库/公开资料`。请求 `研发知识库/公开资料/API` 通过，`研发知识库/财务` 被拒绝。通过授权不代表远端一定存在，因此后台仍调用 Resolver；远端删除目录时任务以路径不存在失败。

#### 异常与边界

- 不能用简单字符串 `startsWith` 让 `公开资料-私密` 命中 `公开资料`；授权必须遵循路径段边界。
- 路径授权失败在创建 Job 前发生，不留下失败任务。
- 权限检查和远端解析之间可能发生变化；最终钉钉 API 权限错误仍会使任务失败。

#### 如何验证

对应测试位于 `DocumentDeliveryServiceImplTests` 和 `DingtalkWikiDocumentPathResolveServiceTests`。人工测试使用同一客户端分别请求授权根、授权子路径、相似前缀和完全无关路径，预期前两者受理，后两者 403。

### 6.3 幂等创建与客户端隔离

#### 解决什么问题

创建请求返回前可能网络超时，调用方会重试。系统必须复用相同任务，同时确保客户端只能查看自己的任务。

#### 代码如何实现

1. Service 校验 `Idempotency-Key`：去首尾空格、转小写、最长 128，只允许字母、数字、点、下划线、冒号和连字符。
2. `DocumentDeliveryRequestFingerprint` 把路径、递归标志和刷新策略规范化后计算 SHA-256。
3. Mapper 先按 `(client_id,idempotency_key)` 查询。存在且指纹相同则返回已有任务；指纹不同抛 `DOCUMENT_DELIVERY_IDEMPOTENCY_CONFLICT`。
4. 不存在时插入 Job。数据库唯一索引处理两个并发请求同时通过预查询的竞态；捕获 `DuplicateKeyException` 后读取获胜记录，再比较指纹。
5. `requireJob` 使用 `delivery_id + 当前 client_id` 查询。其他客户端访问时表现为 `DOCUMENT_DELIVERY_NOT_FOUND`，而不是“禁止访问”，避免泄露 ID 存在性。

#### 正常链路示例

客户端 A 用 Key `Order:001` 创建路径 X，服务规范化为 `order:001` 并插入任务。A 重发完全相同请求，收到相同 `deliveryId`。A 用同一 Key 请求路径 Y，收到 HTTP 409。客户端 B 可以独立使用 `order:001`，因为唯一范围包含 Client ID。

#### 异常与边界

- Key 缺失由全局异常处理返回 `400 PARAM_ERROR`。
- 创建 Job 成功但线程池拒绝执行时，Job 被标记 `FAILED/DOCUMENT_DELIVERY_BUSY`，接口返回 503；相同请求重试会复用这个失败任务，不会自动重新调度。
- 当前没有“重新执行已有失败任务”的 API，调用方需要新 Key。

#### 如何验证

对应测试：`DocumentDeliveryRequestFingerprintTests`、`DocumentDeliveryJobMapperTests`、`DocumentDeliveryServiceImplTests`、鉴权集成测试。重点覆盖大小写归一、不同请求冲突、并发唯一键和跨客户端不可见。

### 6.4 交付编排与状态机

#### 解决什么问题

交付要依次完成路径验证、底层导出、结果筛选和 ZIP 打包，每一步都可能耗时或失败。状态机让调用方知道任务当前在哪里。

#### 代码如何实现

1. 创建 Job 状态为 `PENDING`，写 `document_delivery_job`，然后提交 `runDelivery` 到 `documentDeliveryExecutor`。
2. `runDelivery` 标记 `RESOLVING` 并解析路径。
3. 标记 `EXPORTING`，把交付请求转换为 `DingtalkMarkdownExportCreateRequest`。输出目录固定来自 `DOCUMENT_DELIVERY_OUTPUT_DIRECTORY`，不信任外部物理路径。
4. 保存底层 `export_job_id`，按 `DINGTALK_EXPORT_POLL_INTERVAL_SECONDS` 轮询，最长等待 `DINGTALK_JOB_TIMEOUT_SECONDS`。
5. 导出终态后，查询 `SUCCESS/SKIPPED` 文档作为可打包集合，查询 `FAILED` 文档作为失败报告。
6. 可打包集合为空时交付失败；否则进入 `PACKAGING`，调用 `DocumentPackageService`。
7. ZIP 成功后写路径、大小、计数，状态为 `SUCCESS`，并设置 `expires_at=finishedAt+保留小时数`。

状态：`PENDING -> RESOLVING -> EXPORTING -> PACKAGING -> SUCCESS`，任一阶段可进入 `FAILED`；成功到期后进入 `EXPIRED`。

#### 正常链路示例

底层导出共有 10 篇：8 成功、1 跳过、1 失败。交付模块把 9 篇加入 ZIP，并写一条失败报告；交付 Job 为 `SUCCESS`，`exportedDocs=9`、`failedDocs=1`，消息说明部分文档失败，调用方仍可下载。

#### 异常与边界

- 底层 Job 因文档数量上限失败时，交付层保留 `DOCUMENT_DELIVERY_LIMIT_EXCEEDED`，不泛化成普通导出失败。
- 等待导出超时、路径失败、没有可打包文档和打包失败都会终结 Job 并记录错误。
- 交付线程阻塞轮询底层 Job；大量并发任务可能占满固定 2 线程。

#### 如何验证

对应测试：`DocumentDeliveryIntegrationTests`、`DocumentDeliveryServiceImplTests`、Controller 测试。覆盖状态推进、部分失败打包、无成功文档、路径映射、超限透传、线程池拒绝和下载准备判断。

### 6.5 ZIP 打包与下载安全

#### 解决什么问题

文档缓存里的名称和路径来自外部内容。如果直接放入 ZIP，可能产生 `../`、绝对路径、重复条目、符号链接或无限大包。打包服务必须只输出受控、唯一、完整的 ZIP。

#### 代码如何实现

1. `ZipDocumentPackageService.packageExport` 以导出 Job 的输出根为可信根，在 `.packages` 下准备 `<deliveryId>.zip.part`。
2. 对每个可打包文档读取 `local_path`；不存在或无有效文件时跳过，不凭请求临时拼接任意路径。
3. `SafeZipEntryNamePolicy` 根据 `source_path_json` 和文件相对路径生成条目名，移除危险片段并阻止绝对路径和逃逸。
4. 文档根名冲突时追加 `dentryUuid` 后缀；最终条目仍冲突则失败，不静默覆盖。
5. 文件遍历不跟随符号链接，只打包普通文件。
6. `LimitedOutputStream` 对实际 ZIP 输出字节计数，超过 `max-package-size-bytes` 立即失败并删除 `.part`。
7. 若存在失败文档，写 `_failed-documents.json`，包含文档名、来源路径、错误码和安全错误消息。
8. 至少成功加入一篇文档后才发布；优先原子移动为正式 ZIP。
9. `download` 只允许当前客户端自己的 `SUCCESS` 且未过期任务，并验证物理文件存在。

#### 正常链路示例

两个不同目录都有 `README.md`。Entry Policy 把来源目录纳入 ZIP 路径；若清洗后根名仍碰撞，第二个文档加 UUID 后缀。ZIP 完成前只有 `.part`，下载接口看不到；正式移动后 Job 才更新为 `SUCCESS`。

#### 异常与边界

- ZIP 超限返回 `DOCUMENT_DELIVERY_LIMIT_EXCEEDED`，不会保留半成品。
- 任务未成功下载返回 `DOCUMENT_DELIVERY_NOT_READY`；包缺失返回 `DOCUMENT_DELIVERY_PACKAGE_NOT_FOUND`；过期返回 HTTP 410。
- 路径超出可信根、符号链接、重复条目或无可打包文件均失败。
- 当前 ZIP 下载由应用进程直接流向客户端，没有 Range、CDN 或签名 URL。

#### 如何验证

对应测试：`ZipDocumentPackageServiceTests`、`SafeZipEntryNamePolicyTests`、Controller 下载测试。覆盖目录穿越、重复根、符号链接、包大小、失败报告、临时文件、Content-Type 与 Content-Disposition。

### 6.6 生命周期清理与启动恢复

#### 解决什么问题

ZIP 若永久保留会耗尽磁盘；应用崩溃会遗留非终态 Job 和 staging/part 文件。生命周期子模块让这些状态最终可解释、可清理。

#### 代码如何实现

- 成功任务设置 `expires_at`，默认完成后 24 小时。
- `DocumentDeliveryCleanupScheduler` 默认每次执行结束 30 分钟后再次运行。
- Cleanup Service 先把输出根解析为真实目录，只认可其直接子目录 `.packages` 和 `.staging`，并拒绝符号链接。
- 对已到期 `SUCCESS` Job，只删除 `.packages` 的直接 `.zip` 文件；删除成功后条件更新为 `EXPIRED`。
- 同时删除早于保留阈值的 `.zip.part` 和 staging 子目录。
- `DocumentDeliveryRecoveryRunner` 在应用启动时执行一次，以 `job-timeout-seconds` 作为陈旧阈值，将过旧的 `PENDING/RESOLVING/EXPORTING/PACKAGING` 任务改为 `FAILED/DOCUMENT_DELIVERY_INTERRUPTED`。

#### 正常链路示例

交付在 10:00 成功，保留期 24 小时，`expires_at` 为次日 10:00。即使清理 Scheduler 到 10:15 才执行，10:00 以后下载方法也会根据时间直接返回过期；10:15 删除 ZIP 后把状态更新为 `EXPIRED`。

#### 异常与边界

- 输出根不存在、无法解析或受管子目录是符号链接时，Cleanup 记录 WARN 并跳过，不扩大删除范围。
- 文件删除失败时不把 Job 标为 `EXPIRED`，避免数据库声称已清理。
- 启动恢复只处理超过阈值的任务；刚更新的非终态任务不会立即失败。
- 恢复不会继续原流程，调用方必须使用新幂等 Key 重建任务。

#### 如何验证

对应测试：`DocumentDeliveryCleanupServiceTests` 和 `DocumentDeliveryRecoveryServiceTests`。人工测试可将保留期和清理间隔调小，在隔离输出目录观察 ZIP 删除和状态变化；测试后恢复生产值并清理测试客户端与文件。

## 7. 核心调用链与数据流

```mermaid
sequenceDiagram
    participant Client as 外部客户端
    participant Filter as 鉴权过滤器
    participant Delivery as 交付 Service
    participant DB as MySQL
    participant Export as 钉钉导出模块
    participant Zip as ZIP Service
    participant FS as 受管文件目录
    Client->>Filter: POST + Client/API Key/Idempotency Key
    Filter->>DB: 查询客户端与 Key 哈希
    Filter->>Delivery: 建立 ClientRequestContext
    Delivery->>DB: 查询路径授权和幂等记录
    Delivery->>DB: INSERT Job(PENDING)
    Delivery-->>Client: 202 + deliveryId
    Delivery->>Export: 创建导出并轮询终态
    Export-->>Delivery: 文档状态和缓存路径
    Delivery->>Zip: packageExport(...)
    Zip->>FS: 写 .part，校验后发布 .zip
    Zip-->>Delivery: 路径、大小和计数
    Delivery->>DB: UPDATE SUCCESS/expiresAt
    Client->>Delivery: GET 状态/下载
    Delivery-->>Client: JSON 或 application/zip
```

身份在 Filter 中建立，授权与幂等在任何昂贵异步操作前完成。HTTP 创建只等待 Job 入库和线程提交。后台任务通过 `export_job_id` 连接两级状态；ZIP 发布成功后才把下载元数据写入数据库。查询和下载始终重新按当前 Client ID 读取 Job，不依赖调用方传回可信身份。

## 8. 数据、接口与配置

### 8.1 数据结构

| 表 | 关键字段 | 约束与生命周期 |
| --- | --- | --- |
| `document_delivery_client` | `client_id`、名称、`api_key_hash`、`enabled` | Client ID 唯一；只存 SHA-256；`legacy` 固定禁用 |
| `document_delivery_client_path` | `client_id`、`allowed_path_prefix` | 外键到客户端，删除客户端时级联；一个客户端可多路径 |
| `document_delivery_job` | `delivery_id`、`client_id`、幂等 Key/指纹、来源、状态、`export_job_id`、包元数据、计数、错误、时间 | Delivery ID 唯一；客户端+幂等 Key 唯一；客户端外键限制删除 |

V3 创建交付 Job；V4 引入客户端并为旧记录暂填 `legacy`；V5 把多路径拆表；V6 增加归属外键；V7 固定禁用 legacy；V8 增加幂等字段和唯一索引。已执行迁移不能回写修改。

### 8.2 接口契约

所有交付接口都要求：

```http
X-Client-Id: <client-id>
X-Api-Key: <plain-api-key>
```

创建还要求：

```http
POST /api/document-deliveries
Idempotency-Key: delivery-20260806-001
Content-Type: application/json

{"path":"知识库/目录","includeSubfolders":true,"refreshPolicy":"REFRESH_IF_STALE"}
```

成功返回 `202 Accepted`，`Location: /api/document-deliveries/{deliveryId}`。查询为 `GET /api/document-deliveries/{deliveryId}`；下载为 `GET /api/document-deliveries/{deliveryId}/download`，成功 Content-Type 为 `application/zip`。

统一错误结构为 `{"error":{"code":"...","message":"..."}}`。主要 HTTP 映射：400 参数/策略/状态，401 未认证，403 客户端禁用或路径禁止，404 当前客户端下任务不存在，409 幂等冲突，410 过期，503 线程池繁忙，500 未预期异常且隐藏内部细节。

### 8.3 配置

| 环境变量 | 默认值 | 作用与错误表现 |
| --- | --- | --- |
| `DOCUMENT_DELIVERY_OUTPUT_DIRECTORY` | 系统临时目录下 `data-platform-document-delivery` | 缓存、`.packages`、`.staging` 根；不可写时任务失败 |
| `DOCUMENT_DELIVERY_PACKAGE_RETENTION_HOURS` | 24 | ZIP 有效期和陈旧临时文件阈值 |
| `DOCUMENT_DELIVERY_CLEANUP_INTERVAL_MINUTES` | 30 | 清理固定延迟 |
| `DOCUMENT_DELIVERY_MAX_DOCUMENTS_PER_JOB` | 1000 | 收集超限时失败 |
| `DOCUMENT_DELIVERY_MAX_PACKAGE_SIZE_BYTES` | 1073741824 | 实际 ZIP 字节上限 1 GiB |
| `DOCUMENT_DELIVERY_MAX_ATTACHMENT_SIZE_BYTES` | 104857600 | 传给导出下载的单文件上限 100 MiB |
| `DINGTALK_JOB_TIMEOUT_SECONDS` | 7200 | 等待导出和启动恢复陈旧阈值 |
| `DINGTALK_EXPORT_POLL_INTERVAL_SECONDS` | 2 | 交付轮询底层 Job 的间隔 |

客户端和授权路径不是环境变量，当前通过 Flyway 后的数据库数据管理。生成 Key 哈希可使用可信离线工具计算 SHA-256；文档和日志中只放占位符，不放真实 Key。

## 9. 并发、容量与健壮性

- 交付执行器固定 2 线程、队列 1000；创建时若线程池拒绝，Job 先落失败再返回 503。
- 数据库唯一索引解决同客户端并发幂等竞态；先查再插只是快速路径，不能删除 DuplicateKey 兜底。
- 每个交付线程会阻塞轮询一个底层 Job，最多 `job-timeout-seconds`；这是扩容的主要瓶颈之一。
- 文档数、附件和 ZIP 分别有限制，避免一个任务无界消耗数据库、网络和磁盘。
- 部分失败被显式打包报告，不静默宣称全量成功；完全无可打包文档则失败。
- 清理操作限定真实受管目录且拒绝符号链接，宁可跳过也不扩大删除范围。
- 当前没有速率限制、每客户端并发配额、任务取消、队列指标、磁盘水位降级或多实例协调。

## 10. Task 实现记录

### Task 2026-07-31：文档交付 MVP

- 背景与目标：底层导出需要调用方提供物理输出目录，不能直接作为稳定外部交付接口；需要用 Wiki 路径申请并得到 ZIP。
- 增强前：只有底层导出 Job，没有交付实体、状态、打包和下载接口。
- 增强后：调用方可创建交付、轮询状态、在成功后下载 ZIP；Service 负责路径解析、导出等待和打包。
- 方案与取舍：在导出模块之上新增业务编排而不侵入单文档 Worker；沿用进程内异步模型以快速形成纵向闭环。
- 实现步骤：V3 建表和 Mapper；新增 DTO/VO/状态；实现路径解析接口；实现 ZIP Service；编排创建/等待/打包；Controller 暴露创建、查询和下载。
- 代码改动：`DocumentDeliveryJob`、`DocumentDeliveryJobMapper`、`DocumentDeliveryController`、`DocumentDeliveryServiceImpl`、`DingtalkWikiDocumentPathResolveService`、`ZipDocumentPackageService`、V3。
- 链路与数据：Delivery Job 保存关联 `export_job_id` 和最终 `package_path`；状态从 PENDING 经过三阶段进入终态。
- 自动化测试：Controller、DTO、Mapper、路径、ZIP、Service 和集成测试；当前全量回归通过。
- 人工测试：POST 创建、轮询、下载并解压；核对交付计数和导出文档记录；失败时先查 `deliveryId`，再查 `exportJobId`。
- 影响与限制：MVP 尚未解决客户端身份、跨客户端隔离、幂等和完整生命周期。

### Task 2026-08-04：API、ZIP 与中断恢复加固

- 背景与目标：MVP 对请求/响应边界、ZIP 条目来源和应用重启后的残留状态保护不足。
- 增强前：API 错误语义较宽松，恶意来源路径可能影响 ZIP 条目，重启后旧任务可能长期停在非终态。
- 增强后：API 明确 202/Location、刷新策略和错误码；ZIP 拒绝路径逃逸、符号链接和重复条目；启动时终结陈旧任务。
- 方案与取舍：ZIP 条目统一通过 Policy 生成，不在多个遍历分支各自清洗；重启采用“明确失败、要求重发”，没有实现复杂续跑。
- 实现步骤：收紧 DTO/Controller/全局错误映射；增加 `SafeZipEntryNamePolicy` 和包大小/临时文件保护；增加 Recovery Runner/Service 和条件 SQL。
- 代码改动：Controller、Service、`GlobalExceptionHandler`、ZIP/Entry Policy、Recovery 类、Job Mapper XML 与测试。
- 链路与数据：非终态陈旧 Job 更新为 `FAILED/DOCUMENT_DELIVERY_INTERRUPTED`；危险 ZIP 在正式发布前失败并删除 `.part`。
- 自动化测试：Controller 13 个、ZIP 8 个、Entry Policy 5 个、Recovery 2 个相关测试当前通过。
- 人工测试：构造含 `../`、绝对路径、同名文档和符号链接的隔离缓存，预期不产生危险条目；模拟旧非终态记录后重启，预期被标失败。
- 影响与限制：中断任务不会自动恢复；必须用新 Key 重新提交。

### Task 2026-08-05：客户端隔离、幂等与交付生命周期

- 背景与目标：外部系统共享交付 API 时需要身份、路径权限和重复请求保护；ZIP 还需要容量和过期清理。
- 增强前：任务没有可靠客户端归属，重复创建可能产生多个导出，包长期占磁盘。
- 增强后：交付 API 使用客户端 ID/API Key；任务与路径按客户端隔离；相同请求幂等复用；文档、附件和 ZIP 有上限；包到期后不可下载并定时清理。
- 方案与取舍：客户端配置存数据库并只存 Key 哈希；幂等同时使用查询、唯一索引和请求指纹；本地清理严格限定受管目录。
- 实现步骤：V4-V8 演进客户端/路径/归属/幂等结构；增加 Filter、Verifier、Context；Service 前置授权和幂等；增加容量配置；成功时写有效期；Scheduler 清理包与临时目录。
- 代码改动：`DocumentDeliveryWebConfig`、security/idempotency/cleanup 包、`DocumentDeliveryServiceImpl`、`DocumentDeliveryProperties`、V4-V8、三个 Mapper XML 和相关测试。
- 链路与数据：身份从 Filter 进入上下文；Job 插入前绑定 Client ID/Key/指纹；查询下载使用复合条件；清理删除成功后条件更新 EXPIRED。
- 自动化测试：鉴权过滤器 7 个、鉴权集成 2 个、指纹 3 个、Job Mapper 8 个、Service 20 个、清理 5 个及迁移测试当前通过。
- 人工测试：两客户端用相同/不同 Key 创建、交叉查询、请求未授权路径、等待到期并下载；预期隔离、409、403、410 和清理行为与文档一致。
- 影响与限制：没有客户端管理 API、Key 轮换协议、每客户端配额或分布式限流。

### Task 2026-08-06：按大模块重建开发者文档

- 背景与目标：原资料同时包含过期规划和当前实现，交付模块的鉴权、幂等、ZIP 与生命周期边界不易一次看全；目标是给新人一份可独立接手本模块的文档。
- 增强前：模块说明分散，聚合手册把导出内部细节和交付职责混写，历史安全增强缺少统一的前后关系。
- 增强后：本文件成为交付模块唯一开发者文档，按六个子模块解释身份、授权、幂等、编排、ZIP、清理恢复，并保留三组关键功能演进。
- 方案与取舍：只展开交付内部实现；钉钉导出通过稳定接口、状态和缓存记录描述并链接对应模块文档，避免复制两份会漂移的实现说明。
- 实现步骤：核对 Controller、Filter、Service、Mapper、V3-V8、配置、测试和 Git 历史；重写当前链路；补充输入输出、异常、测试、排障和扩展条件。
- 代码改动：没有修改业务代码；文档改动为 `docs/modules/02-document-delivery.md`、AI 项目事实和 README 入口。
- 链路与数据：接口、状态机、客户端归属、幂等唯一键、ZIP 路径和生命周期行为均未改变。
- 自动化测试：2026-08-06 运行 `mvn test`，共 173 个测试，172 通过、0 失败、0 错误、1 个容量 smoke 默认跳过；Markdown 链接、围栏和 `git diff --check` 通过。
- 人工测试：从 README 打开本文件，按创建、查询、下载链路定位实际类、SQL 和配置；预期跨模块细节只通过导出模块链接展开。
- 影响与限制：未执行真实客户端和真实钉钉端到端；生产权限、域名和磁盘行为仍待人工验收。

## 11. 排障手册

| 现象 | 最可能原因 | 查看位置 | 定位步骤 | 处理或恢复 |
| --- | --- | --- | --- | --- |
| 401 | Client ID 未注册、Key 错误或头缺失 | Filter 响应、客户端表 | 核对 ID、SHA-256 哈希和请求头；不要打印明文 Key | 修正凭证 |
| 403 CLIENT_DISABLED | 客户端被禁用 | `document_delivery_client.enabled` | 按 Client ID 查询状态 | 确认后启用或更换客户端 |
| 403 PATH_FORBIDDEN | 没有路径或前缀不匹配 | 客户端路径表、请求 path | 按路径段核对授权前缀 | 添加最小必要授权 |
| 409 | 同一 Key 已用于不同请求 | Job 的 Key/指纹 | 比较规范化路径、递归、刷新策略 | 为新业务请求换新 Key |
| 503 BUSY | 交付执行器拒绝任务 | Job 错误、线程日志 | 检查并发任务、队列和阻塞轮询 | 降低流量；失败任务用新 Key 重建 |
| 长期 EXPORTING | 底层 Job 未终态或轮询线程阻塞 | `export_job_id`、两级任务表和日志 | 先查 Delivery，再查 Export Job 和文档计数 | 等待超时或处理底层故障 |
| PACKAGE_FAILED/LIMIT_EXCEEDED | 缓存缺失、危险路径、磁盘或 ZIP 超限 | ZIP 日志、`.packages`、配置 | 查可打包文档路径、磁盘和上限 | 修复缓存/容量后新建任务 |
| 404 查询不到已知 ID | 当前 Client ID 不同或记录不存在 | Job 表的 `client_id` | 核对调用方身份，不对外泄露其他客户端 | 使用原客户端查询 |
| 410 EXPIRED | 已超过 `expires_at` | Job 时间和 `.packages` | 比较当前时间、文件与状态 | 用新 Key 重新生成 |
| 重启后 INTERRUPTED | Job 超过恢复阈值且未终态 | Recovery 日志、Job 错误 | 核对部署时间和 `updated_at` | 新 Key 重建，不手改状态 |

## 12. 如何继续扩展

- 新增来源：扩展 `DocumentSourceType`，为新来源实现 `DocumentPathResolveService` 和导出/缓存契约；不要把来源分支塞进 Controller。同步更新本模块和新来源模块文档。
- 实现 `USE_CACHE`：先定义缓存新鲜度和缺失语义，再修改创建策略验证、导出调用和测试；枚举已有值不代表已支持。
- 实现 `FORCE_REFRESH`：必须明确并发刷新同一文档时的版本发布、钉钉限流和旧交付一致性。
- 增加任务重试：区分“复用原 Delivery ID”与“创建新尝试”，保持幂等 Key 语义，避免一个失败 Job 被静默重新执行。
- 多实例扩展：需要共享缓存/ZIP 或对象存储、持久化任务调度、单任务所有权、幂等 Worker、清理 Leader 和可观测队列。
- 客户端管理：增加管理面之前先定义管理员鉴权、Key 只显示一次、轮换窗口、审计和最小路径授权。

已知限制：固定 2 个交付线程阻塞轮询；无取消/续跑/重试 API；无 Key 生命周期和客户端管理；本地文件不天然支持多实例；无生产速率限制、健康检查、指标和告警。达到并发任务长期占满线程池、单机磁盘成为瓶颈或需要无中断发布时，应重新设计执行与存储架构。

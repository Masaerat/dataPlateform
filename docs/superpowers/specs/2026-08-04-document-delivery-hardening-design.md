# 文档交付模块稳定化设计

## 1. 背景

文档交付模块第一版已经打通以下主链路：

```text
外部系统提交钉钉 Wiki 路径
  -> 创建交付任务
  -> 增量导出钉钉文档到服务端本地目录
  -> 生成 ZIP
  -> 查询任务状态
  -> 下载 ZIP
```

第一版适合内部联调，但在多系统并发调用、进程重启、缓存更新失败、接口鉴权和文件清理方面仍缺少生产保障。本设计定义下一阶段的稳定化范围，不包含 Wiki 分类、RAG、全文搜索或前端页面。

## 2. 已确认决策

### 2.1 刷新策略

当前阶段只支持 `REFRESH_IF_STALE`。

- 请求不传 `refreshPolicy` 时，默认使用 `REFRESH_IF_STALE`。
- 显式传入 `REFRESH_IF_STALE` 时正常受理。
- 传入 `USE_CACHE` 或 `FORCE_REFRESH` 时返回 `DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED`。
- 本阶段不实现纯本地缓存交付，也不实现强制全量刷新。

`REFRESH_IF_STALE` 的语义为：访问钉钉获取远端版本信息，远端未变化且本地缓存完整时复用本地文件；远端已变化或本地缓存缺失时重新导出。

### 2.2 多系统调用

文档交付接口按多个外部系统共同调用设计，不使用所有系统共享的单一身份。

每个调用系统具有独立的：

- `clientId`；
- API Key；
- 启用状态；
- 可选的钉钉路径访问范围；
- 任务和下载资源归属。

调用系统只能创建允许路径范围内的任务，并且只能查询和下载自己创建的交付任务。系统之间的幂等键和任务数据相互隔离。

### 2.3 缓存发布

不再原地删除并覆盖上一版成功缓存。每次需要重新导出的文档先写入任务级临时目录，成功后再发布为不可变版本目录。

```text
.staging/{exportJobId}/{dentryUuid}
  -> 写入正文、图片、附件和 manifest
  -> 校验 README.md 与 manifest.json
  -> 原子移动到 cache/{workspace}/{dentryUuid}/{versionKey}
  -> 条件更新 dingtalk_document_sync_state
```

导出失败时删除临时目录，上一版成功缓存保持不变。不同任务写入不同临时目录，不允许并发任务共同修改同一个已发布目录。

### 2.4 ZIP 数据来源

ZIP 打包只读取已经发布的本地不可变目录，不在打包阶段访问钉钉。`SUCCESS` 文档使用本次新发布目录，`SKIPPED` 文档使用同步状态表中的已发布目录。

## 3. 目标

- 多个外部系统可以安全、独立地创建、查询和下载交付任务。
- 外部系统重试创建请求时不会产生重复任务。
- 文档刷新失败不会破坏上一版成功缓存。
- 同一路径并发交付不会互相覆盖文件或产生半成品 ZIP。
- 服务重启或线程池拒绝后，任务不会永久停留在非终态。
- ZIP 条目不能包含绝对路径、`.`、`..` 或未经处理的路径分隔符。
- 钉钉文档中的外部链接不能触发任意服务端网络请求。
- 外部响应不暴露服务器绝对路径和内部导出任务 ID。
- 交付包按配置过期并被清理，磁盘使用有明确上限。
- 异步失败通过稳定的 `errorCode` 和 `errorMessage` 返回。

## 4. 非目标

- `USE_CACHE` 和 `FORCE_REFRESH` 的实际执行能力。
- Wiki 分类、RAG、向量化和全文搜索。
- 面向人员用户的登录、角色和组织架构权限。
- 调用系统自助申请、轮换或找回 API Key 的管理页面。
- 跨地域对象存储和 CDN 分发。

## 5. 总体架构

```text
调用系统
  -> ClientAuthenticationFilter
  -> ClientRequestContext
  -> DocumentDeliveryController
  -> DocumentDeliveryService
      -> 幂等任务创建
      -> 钉钉路径解析与增量导出
      -> ImmutableDocumentCachePublisher
      -> SafeZipEntryNamePolicy
      -> ZIP 打包
  -> document_delivery_job
  -> 服务端本地缓存与交付包
```

任务执行仍采用异步模式。创建接口返回 `202 Accepted`，调用方通过状态接口轮询，成功后调用下载接口。

## 6. 调用系统身份与资源归属

### 6.1 鉴权协议

调用方必须通过 HTTPS 发送：

```http
X-Client-Id: system-a
X-Api-Key: <高熵随机密钥>
```

服务端只保存 API Key 的 SHA-256 摘要，不保存明文。API Key 必须由至少 32 字节安全随机数生成。比较摘要时使用常量时间比较。

缺少或错误凭证返回：

```text
401 DOCUMENT_DELIVERY_UNAUTHORIZED
```

客户端被停用返回：

```text
403 DOCUMENT_DELIVERY_CLIENT_DISABLED
```

鉴权过滤器覆盖 `/api/document-deliveries` 及其所有子路径，并兼容 context path 和 Servlet 矩阵参数，不能通过改变 URL 表达形式绕过鉴权。

### 6.2 客户端表

新增 `document_delivery_client`：

```sql
CREATE TABLE document_delivery_client (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    client_id VARCHAR(64) NOT NULL UNIQUE,
    client_name VARCHAR(128) NOT NULL,
    api_key_hash CHAR(64) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL
);
```

本阶段通过数据库或部署脚本维护客户端，不新增管理接口。

### 6.3 客户端路径权限

一个客户端可以访问多个互不相关的钉钉目录。路径权限独立存储，不使用逗号等分隔符拼接：

```sql
CREATE TABLE document_delivery_client_path (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    client_id VARCHAR(64) NOT NULL,
    allowed_path_prefix VARCHAR(1024) NOT NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    CONSTRAINT fk_document_delivery_client_path_client
        FOREIGN KEY (client_id) REFERENCES document_delivery_client (client_id)
        ON UPDATE CASCADE ON DELETE CASCADE
);
```

按 `client_id` 查询全部 `allowed_path_prefix`。请求路径只要与任意一条权限路径按完整 `/` 路径段匹配，就允许创建任务；没有配置任何路径时默认拒绝全部路径。`.`、`..` 路径段直接拒绝，不能通过路径回退绕过授权。

V5 迁移先把 `document_delivery_client.allowed_path_prefix` 的非空历史值搬入新表，再删除客户端表旧字段，保证已有客户端权限不丢失。

### 6.4 任务归属

`document_delivery_job` 新增：

```text
client_id
idempotency_key
request_fingerprint
```

查询和下载使用：

```text
WHERE delivery_id = ? AND client_id = ?
```

没有归属权限时统一返回 `404 DOCUMENT_DELIVERY_NOT_FOUND`，避免泄露其他系统的任务是否存在。

V4 将改造前的历史任务归属为 `legacy`。V6 创建同名停用客户端并为任务表增加客户端外键，V7 无条件把可能已存在的同名客户端重置为系统保留、停用且无有效密钥的状态。该客户端不能通过接口鉴权，只用于保持历史任务归属完整。删除客户端时使用 `RESTRICT` 保留任务审计记录。

## 7. 幂等创建

创建请求必须携带：

```http
Idempotency-Key: system-a-business-request-001
```

数据库增加唯一约束：

```text
UNIQUE(client_id, idempotency_key)
```

`request_fingerprint` 使用规范化请求体的 SHA-256，参与规范化的字段为：

```text
path
includeSubfolders
refreshPolicy
```

规范化规则：

- `includeSubfolders` 未传时按 `true` 计算；
- `refreshPolicy` 未传时按 `REFRESH_IF_STALE` 计算；
- `Idempotency-Key` 必须为非空字符串，最大长度 128 个字符，只允许 `[A-Za-z0-9._:-]`；
- `Idempotency-Key` 去除首尾空白后使用 `Locale.ROOT` 统一转为小写，因此 Key 不区分大小写。

处理规则：

- 首次请求：创建任务并返回新的 `deliveryId`。
- 相同客户端、相同幂等键、相同指纹：返回已有任务，不重复导出。
- 相同客户端、相同幂等键、不同指纹：返回 `409 DOCUMENT_DELIVERY_IDEMPOTENCY_CONFLICT`。
- 不同客户端可以使用相同幂等键，任务仍按 `client_id` 完全隔离。
- 两个并发请求同时首次写入时，由数据库联合唯一约束决定胜出任务；插入失败方重新查询并执行相同的指纹比较。

V8 迁移为历史任务生成 `legacy-{deliveryId}` 幂等键和 64 位零指纹，保证多条历史数据可以安全建立联合唯一索引。

## 8. 安全的本地缓存

### 8.1 不可变版本目录

已发布目录一旦成功，不再被导出线程修改。目录版本键由远端版本和更新时间的 SHA-256 前 16 位生成；如果远端缺少版本信息，则加入导出任务 ID 保证唯一。

### 8.2 条件更新同步状态

更新 `dingtalk_document_sync_state` 时必须防止旧任务覆盖新任务。只有以下条件成立时才允许更新：

- 当前记录不存在；或
- 当前记录的 `remote_updated_at` 早于本次文档；或
- 更新时间相同且远端版本与本次版本相同。

如果条件更新未生效，本次已发布目录仍保持不可变，但不能替换同步状态指针，后续由缓存清理任务删除未引用版本。

### 8.3 缓存完整性

复用缓存前至少检查：

- 本地路径位于配置的缓存根目录内；
- 目录存在；
- `README.md` 存在且是普通文件；
- `manifest.json` 存在且可解析；
- manifest 中的 `dentryUuid` 与当前文档一致。

## 9. ZIP 安全

所有 ZIP 条目名称必须经过统一策略处理：

- 每个路径段分别清洗；
- 拒绝空段、`.` 和 `..`；
- 拒绝绝对路径和盘符；
- 最终名称统一使用 `/`；
- 清洗后发生重名时追加稳定的短 `dentryUuid` 后缀；
- 写入前再次验证条目不以 `/` 开头且不包含 `../`。

打包过程使用临时文件：

```text
{deliveryId}.zip.part -> 写入并关闭 -> 原子移动为 {deliveryId}.zip
```

失败时删除 `.part` 文件，不留下可下载的半成品。

## 10. 远程下载安全

文档中的普通 HTTP 链接默认不下载。需要本地化的附件必须满足：

- 协议为 HTTPS；
- 主机在 `dingtalk.export.allowed-download-hosts` 配置中；
- DNS 解析结果不是回环、链路本地、私网或组播地址；
- 重定向后的每一跳重新执行相同校验；
- 响应大小不超过单附件上限。

不满足条件时保留原链接，并在 manifest 的 warnings 中记录，不令整篇文档失败。

补充约束：

- 普通网页 URL、纯 IP 页面地址以及没有受支持附件扩展名的链接不进入附件下载流程；附件识别采用保守扩展名白名单，不能把域名后缀、版本号或服务端页面后缀当作附件。
- 重定向最多 5 次，相对 `Location` 按当前地址解析，每一跳都重新执行协议、允许主机和 DNS 校验。
- 单附件默认上限为 100 MiB；既校验 `Content-Length`，也累计实际流式读取字节数，不能依赖服务端声明值。
- 下载先写入同目录 `.part` 文件，成功后原子替换目标文件；失败、超限或中断时立即关闭连接并删除半成品，禁止为连接复用继续排空超限或错误响应体。
- 钉钉导出 API 返回的 Markdown、DOCX 和其他格式下载地址同样执行该策略，不存在内部绕过路径。
- DNS 安全校验返回的地址必须直接用于实际连接，不能由 HTTP 客户端再次独立解析；连接和响应体流式读取都必须受超时控制。
- `DINGTALK_ALLOWED_DOWNLOAD_HOSTS` 使用英文逗号分隔的精确主机名，不支持协议、路径和通配符；空列表拒绝所有下载。

钉钉应用凭证只允许通过 `DINGTALK_APP_KEY`、`DINGTALK_APP_SECRET` 和 `DINGTALK_OPERATOR_ID` 注入。App Key 或 App Secret 为空时应用启动失败。仓库历史中已暴露的旧凭证必须在钉钉开放平台撤销并轮换。

## 11. 任务恢复与超时

### 11.1 启动对账

应用启动时扫描超过恢复阈值且仍为以下状态的任务：

```text
PENDING
RESOLVING
EXPORTING
PACKAGING
```

本阶段不自动续跑中断任务，而是将其标记为 `FAILED`：

```text
DOCUMENT_DELIVERY_INTERRUPTED
```

对应的钉钉导出任务和活动文档也要终结，临时目录由清理任务删除。调用方使用新的幂等键重新发起任务。

### 11.2 线程池拒绝

任务入库后如果提交线程池失败，必须立即把任务更新为 `FAILED`，并返回 `503 DOCUMENT_DELIVERY_BUSY`，不能遗留永久 `PENDING` 任务。

### 11.3 文档超时

超时不能只更新数据库状态。导出 worker 必须响应中断，并在写文件、等待钉钉任务和下载附件等阶段检查取消信号。任务确认 worker 已终止后才能进入最终统计和打包。

## 12. 对外接口契约

### 12.1 创建任务

```http
POST /api/document-deliveries
X-Client-Id: system-a
X-Api-Key: ******
Idempotency-Key: business-request-001
```

成功返回 `202 Accepted`，并通过 `Location` 返回状态地址。
同一个客户端后续重试时必须继续使用同一个 `Idempotency-Key`；Key 不区分大小写，但不能把同一个 Key 用于不同请求参数。

当前只接受：

```json
{
  "path": "知识库/目录A/目录B",
  "includeSubfolders": true,
  "refreshPolicy": "REFRESH_IF_STALE"
}
```

### 12.2 查询任务

响应保留：

```text
deliveryId
status
path
sourceType
packageSizeBytes
downloadUrl
totalDocs
exportedDocs
failedDocs
startedAt
finishedAt
expiresAt
message
errorCode
errorMessage
```

响应移除内部字段：

```text
exportJobId
packagePath
```

### 12.3 下载任务

下载接口必须同时校验客户端身份、任务归属、任务状态、过期时间和 ZIP 是否存在。过期返回 `410 DOCUMENT_DELIVERY_EXPIRED`。

## 13. 文件生命周期与容量限制

**Task 8 状态：已完成。** 本任务仅清理交付 ZIP 与受控临时目录；共享文档缓存保持不变。

新增配置：

```yaml
document-delivery:
  package-retention-hours: 24
  cleanup-interval-minutes: 30
  interrupted-job-threshold-minutes: 10
  max-documents-per-job: 1000
  max-package-size-bytes: 1073741824
  max-attachment-size-bytes: 104857600
```

任务成功时设置 `expiresAt`。清理任务执行：

- 删除已过期 ZIP；
- 把任务状态更新为 `EXPIRED`；
- 删除超时遗留的 `.staging` 和 `.part`；
- 本任务不删除不可变共享文档缓存目录。

共享文档缓存与交付 ZIP 分开管理，ZIP 过期不能删除仍被同步状态引用的文档缓存。

## 14. 错误码

新增或正式启用：

```text
DOCUMENT_DELIVERY_UNAUTHORIZED
DOCUMENT_DELIVERY_CLIENT_DISABLED
DOCUMENT_DELIVERY_NOT_FOUND
DOCUMENT_DELIVERY_IDEMPOTENCY_CONFLICT
DOCUMENT_DELIVERY_INTERRUPTED
DOCUMENT_DELIVERY_BUSY
DOCUMENT_DELIVERY_EXPIRED
DOCUMENT_DELIVERY_LIMIT_EXCEEDED
DOCUMENT_DELIVERY_UNSAFE_PATH
DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED
```

## 15. 测试要求

- 两个客户端不能查询或下载彼此任务。
- 相同客户端和幂等键只创建一次任务，不同请求体返回冲突。
- `USE_CACHE` 和 `FORCE_REFRESH` 被明确拒绝。
- 新版本导出失败时旧缓存仍完整可用。
- 两个任务并发导出同一文档时不会互相删除或覆盖。
- 旧任务晚完成时不能回退同步状态。
- ZIP 路径中的 `..`、绝对路径、分隔符和清洗后重名得到安全处理。
- 服务启动后能终结遗留非终态任务。
- 线程池拒绝不会遗留 `PENDING` 任务。
- 不受信任的 HTTP 链接不会触发下载。
- 任务过期后 ZIP 被删除且下载返回 410。
- 查询失败任务能获得结构化 `errorCode` 和 `errorMessage`。

## 16. 最终验收清单

- [x] 主链路在 `REFRESH_IF_STALE` 下保持可用，端到端测试覆盖 H2、临时目录、客户端鉴权、真实 ZIP 和清理。
- [x] 多系统身份、任务归属和幂等约束生效。
- [x] 缓存更新满足“失败保留旧版、成功发布新版”。
- [x] 并发、重启、拒绝和超时场景不会产生永久非终态任务或半成品 ZIP。
- [x] 外部接口不返回服务器绝对路径、内部导出任务 ID 或其他客户端数据。
- [x] 仓库和默认配置中不存在钉钉明文密钥。
- [ ] 已暴露凭证完成轮换（需要钉钉开放平台或密钥管理系统的外部证据）。
- [x] 完整自动化测试通过，并补充真实异步、并发和安全边界测试。

## 17. Task 9 完成状态

- [x] 已新增多客户端端到端回归测试，仅 stub `DingtalkClient`，保留真实路径解析、导出任务编排、Mapper、嵌套异步、缓存发布、ZIP 和清理链路。
- [x] 已修正已清理 `EXPIRED` 任务下载错误返回 `410 DOCUMENT_DELIVERY_EXPIRED` 的契约差异。
- [x] OpenAPI 已声明客户端鉴权请求头和创建任务的 `202 Accepted`。
- [x] 中文调用文档、README、全量测试、Maven 打包和泄露扫描均已更新或完成验证。

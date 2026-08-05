# 文档交付模块说明

文档交付模块面向已登记的外部调用系统。调用方提交钉钉 Wiki 目录后，服务异步完成路径解析、增量导出和 ZIP 打包；调用方轮询任务状态并在成功后下载交付包。

当前版本只支持钉钉 Wiki 和 `REFRESH_IF_STALE` 刷新策略。接口地址前缀为 `/api/document-deliveries`。

## 鉴权与任务归属

创建任务必须携带下列三个请求头：

```http
X-Client-Id: system-a
X-Api-Key: <部署时分配的高熵密钥>
Idempotency-Key: system-a-business-request-001
```

查询和下载也必须携带 `X-Client-Id` 和 `X-Api-Key`。服务端只保存 API Key 的 SHA-256 摘要。客户端被停用返回 `403 DOCUMENT_DELIVERY_CLIENT_DISABLED`；缺少或错误凭证返回 `401 DOCUMENT_DELIVERY_UNAUTHORIZED`。

每个任务属于创建它的客户端。客户端只能创建已配置路径范围内的任务，并且只能查询、下载自己的任务。访问其他客户端的 `deliveryId` 统一返回 `404 DOCUMENT_DELIVERY_NOT_FOUND`，不会泄露任务是否存在。

## 接口

### 创建交付任务

```http
POST /api/document-deliveries
X-Client-Id: system-a
X-Api-Key: <密钥>
Idempotency-Key: system-a-business-request-001
Content-Type: application/json
```

```json
{
  "path": "知识库A/研发部/项目一",
  "includeSubfolders": true,
  "refreshPolicy": "REFRESH_IF_STALE"
}
```

`path` 必填；`includeSubfolders` 缺省时为 `true`；`refreshPolicy` 缺省时为 `REFRESH_IF_STALE`。服务成功受理时返回 `202 Accepted`，`Location` 指向任务查询地址：

```json
{
  "deliveryId": "del_20260805143000_ab12cd",
  "status": "PENDING",
  "path": "知识库A/研发部/项目一",
  "sourceType": "DINGTALK_WIKI",
  "downloadUrl": null,
  "message": "文档交付任务已创建。"
}
```

### 查询交付任务

```http
GET /api/document-deliveries/del_20260805143000_ab12cd
X-Client-Id: system-a
X-Api-Key: <密钥>
```

```json
{
  "deliveryId": "del_20260805143000_ab12cd",
  "status": "SUCCESS",
  "path": "知识库A/研发部/项目一",
  "sourceType": "DINGTALK_WIKI",
  "packageSizeBytes": 10485760,
  "downloadUrl": "/api/document-deliveries/del_20260805143000_ab12cd/download",
  "totalDocs": 20,
  "exportedDocs": 18,
  "failedDocs": 2,
  "startedAt": "2026-08-05T14:30:02",
  "finishedAt": "2026-08-05T14:31:21",
  "expiresAt": "2026-08-06T14:31:21",
  "message": "交付包已生成，包含 18 个成功文档，2 个文档导出失败。"
}
```

响应不会包含服务器文件路径或内部钉钉导出任务标识。

### 下载交付包

```http
GET /api/document-deliveries/del_20260805143000_ab12cd/download
X-Client-Id: system-a
X-Api-Key: <密钥>
```

成功时返回 `application/zip` 文件流，并使用 `Content-Disposition` 提供下载文件名。未完成的任务返回 `400 DOCUMENT_DELIVERY_NOT_READY`；交付包已过期或已被清理时返回 `410 DOCUMENT_DELIVERY_EXPIRED`。

## 轮询、幂等和刷新策略

创建响应为 `202` 后，调用方应使用 `Location` 或 `deliveryId` 轮询查询接口，直到状态为 `SUCCESS`、`FAILED` 或 `EXPIRED`。只有 `SUCCESS` 响应中的 `downloadUrl` 可用于下载。

同一客户端以相同的 `Idempotency-Key` 和相同请求体重试时，服务返回同一个 `deliveryId`，不会再创建钉钉导出任务。Key 去除首尾空白后不区分大小写，长度最多 128，仅允许英文字母、数字、点、下划线、冒号和连字符。相同 Key 配合不同路径、递归选项或刷新策略时返回 `409 DOCUMENT_DELIVERY_IDEMPOTENCY_CONFLICT`。

当前只支持 `REFRESH_IF_STALE`：远端未变化且本地不可变缓存完整时复用缓存；远端变化或缓存缺失时重新导出。`USE_CACHE` 和 `FORCE_REFRESH` 均不受支持，返回 `400 DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED`；它们不是当前可用能力。

## 状态、打包和清理

正常状态流转为：

```text
PENDING -> RESOLVING -> EXPORTING -> PACKAGING -> SUCCESS
```

解析、导出或打包失败会进入 `FAILED`，到期清理后的任务为 `EXPIRED`。ZIP 仅包含 `SUCCESS` 和 `SKIPPED` 的导出文档；失败文档会写入 `_failed-documents.json`。ZIP 条目会清理绝对路径、`.`、`..` 和不安全分隔符，名称冲突会追加稳定标识，打包失败不会保留半成品。

默认成功包保留 24 小时。清理任务每 30 分钟删除受控 `.packages` 目录中的过期 ZIP，并将对应任务改为 `EXPIRED`；受控 `.staging` 和 `.part` 遗留物也会清理。共享文档缓存不属于该清理范围。

## 常见错误码

| HTTP 状态 | 错误码 | 含义 |
| --- | --- | --- |
| 400 | `PARAM_ERROR` | 请求体、路径或幂等键不合法。 |
| 400 | `DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED` | 使用了不受支持的刷新策略。 |
| 400 | `DOCUMENT_DELIVERY_NOT_READY` | 任务尚未生成可下载的 ZIP。 |
| 400 | `DOCUMENT_DELIVERY_PATH_NOT_FOUND` | 钉钉 Wiki 路径不存在。 |
| 400 | `DOCUMENT_DELIVERY_EXPORT_FAILED` | 导出失败或没有可打包文档。 |
| 400 | `DOCUMENT_DELIVERY_PACKAGE_FAILED` | ZIP 打包失败。 |
| 400 | `DOCUMENT_DELIVERY_LIMIT_EXCEEDED` | 文档、附件或 ZIP 超过容量限制。 |
| 401 | `DOCUMENT_DELIVERY_UNAUTHORIZED` | 缺少或错误的客户端凭证。 |
| 403 | `DOCUMENT_DELIVERY_CLIENT_DISABLED` | 客户端已停用。 |
| 403 | `DOCUMENT_DELIVERY_PATH_FORBIDDEN` | 客户端无权访问请求路径。 |
| 404 | `DOCUMENT_DELIVERY_NOT_FOUND` | 任务不存在或不属于当前客户端。 |
| 409 | `DOCUMENT_DELIVERY_IDEMPOTENCY_CONFLICT` | 同一幂等键对应不同请求。 |
| 410 | `DOCUMENT_DELIVERY_EXPIRED` | ZIP 已过期并不可下载。 |
| 503 | `DOCUMENT_DELIVERY_BUSY` | 异步交付线程池当前繁忙。 |

## 部署配置

下列环境变量由部署密钥系统或运行环境提供，不要把真实值提交到仓库：

```text
DB_URL
DB_USERNAME
DB_PASSWORD
DINGTALK_APP_KEY
DINGTALK_APP_SECRET
DINGTALK_OPERATOR_ID
DOCUMENT_DELIVERY_OUTPUT_DIRECTORY
DOCUMENT_DELIVERY_PACKAGE_RETENTION_HOURS
DOCUMENT_DELIVERY_CLEANUP_INTERVAL_MINUTES
DOCUMENT_DELIVERY_MAX_DOCUMENTS_PER_JOB
DOCUMENT_DELIVERY_MAX_PACKAGE_SIZE_BYTES
DOCUMENT_DELIVERY_MAX_ATTACHMENT_SIZE_BYTES
DINGTALK_ALLOWED_DOWNLOAD_HOSTS
```

默认容量分别为每任务 1000 篇文档、ZIP 1 GiB、单附件 100 MiB。`DINGTALK_ALLOWED_DOWNLOAD_HOSTS` 为空时不会下载普通外部附件；配置时使用英文逗号分隔的精确 HTTPS 下载主机名。

## 验证命令

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DocumentDeliveryIntegrationTests,OpenApiDocumentationTests" test
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd test
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd -DskipTests package
```

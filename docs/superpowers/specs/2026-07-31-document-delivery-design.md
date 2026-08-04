# 文档交付模块设计

> 本文档记录文档交付模块第一版的原始设计。面向多系统调用、缓存安全、任务恢复、鉴权和文件生命周期的稳定化设计，见
> `docs/superpowers/specs/2026-08-04-document-delivery-hardening-design.md`。

## 目标

新增文档交付模块，用于让外部调用方传入一个文档目录路径，并拿到该目录下对应文档的可下载交付包。

第一版只支持钉钉 Wiki 路径，但对外接口和内部模块边界不要和钉钉强绑定。后续如果继续建设 Wiki 分类、文档索引、RAG 入库，可以复用这套文档来源、目录解析和交付边界。

## 第一版范围

本期包含：

- 根据来源路径创建文档交付任务。
- 解析并校验来源路径。
- 复用现有钉钉 Markdown 导出模块，确保文档已经落到本地。
- 将本地已成功导出的文档打包成 zip。
- 查询交付任务状态。
- 下载生成好的 zip 文件。
- 持久化交付任务状态和交付包元数据。

本期不包含：

- Wiki 分类。
- RAG 切片、向量化、检索或索引。
- 全文搜索。
- 前端页面。
- 权限和租户隔离。
- 定时清理交付包。表结构可以预留过期字段，自动清理后续再实现。

## 对外接口

### 创建交付任务

```http
POST /api/document-deliveries
```

请求体：

```json
{
  "path": "知识库名称/目录A/目录B",
  "includeSubfolders": true,
  "refreshPolicy": "REFRESH_IF_STALE"
}
```

字段说明：

- `path`：必填。调用方传入的来源目录路径。第一版表示钉钉 Wiki 路径。
- `includeSubfolders`：选填，默认 `true`。是否包含子目录。
- `refreshPolicy`：选填，默认 `REFRESH_IF_STALE`。控制本地导出文件的复用或刷新策略。

支持的刷新策略：

- `USE_CACHE`：只使用已有本地文件，不主动触发远程导出。
- `REFRESH_IF_STALE`：远程元数据变化或本地文件缺失时重新导出。
- `FORCE_REFRESH`：打包前强制重新导出。

响应：

```json
{
  "deliveryId": "del_20260731143000_ab12cd",
  "status": "PENDING",
  "path": "知识库名称/目录A/目录B",
  "sourceType": "DINGTALK_WIKI",
  "downloadUrl": null,
  "message": "文档交付任务已创建。"
}
```

### 查询交付任务

```http
GET /api/document-deliveries/{deliveryId}
```

响应：

```json
{
  "deliveryId": "del_20260731143000_ab12cd",
  "status": "SUCCESS",
  "path": "知识库名称/目录A/目录B",
  "sourceType": "DINGTALK_WIKI",
  "exportJobId": "exp_20260731143001_ab12cd",
  "packagePath": "E:/exports/dingtalk/.packages/del_20260731143000_ab12cd.zip",
  "packageSizeBytes": 10485760,
  "downloadUrl": "/api/document-deliveries/del_20260731143000_ab12cd/download",
  "totalDocs": 20,
  "exportedDocs": 18,
  "failedDocs": 2,
  "message": "交付包已生成，包含 18 个成功文档，2 个文档导出失败。"
}
```

### 下载交付包

```http
GET /api/document-deliveries/{deliveryId}/download
```

成功响应：

```text
Content-Type: application/zip
Content-Disposition: attachment; filename="del_20260731143000_ab12cd.zip"
```

如果交付包还没准备好，返回业务错误：

```json
{
  "code": "DOCUMENT_DELIVERY_NOT_READY",
  "message": "文档交付包尚未准备完成。"
}
```

## 状态模型

交付任务状态：

- `PENDING`：任务已创建。
- `RESOLVING`：正在解析和校验来源路径。
- `EXPORTING`：正在导出或刷新文档。
- `PACKAGING`：正在生成 zip。
- `SUCCESS`：交付包已生成，可以下载。
- `FAILED`：任务失败。
- `EXPIRED`：交付包已过期。第一版预留状态，不要求实现自动过期。

状态流转：

```text
PENDING -> RESOLVING -> EXPORTING -> PACKAGING -> SUCCESS
                         |           |            |
                         v           v            v
                       FAILED      FAILED       FAILED

SUCCESS -> EXPIRED
```

## 模块结构

新增包：

```text
com.example.dataplatform.documentdelivery
```

建议结构：

```text
controller
  DocumentDeliveryController

service
  DocumentDeliveryService
  DocumentPathResolveService
  DocumentPackageService

service.impl
  DocumentDeliveryServiceImpl
  DingtalkWikiDocumentPathResolveService
  ZipDocumentPackageService

domain.dto
  DocumentDeliveryCreateRequest

domain.vo
  DocumentDeliveryCreateResponse
  DocumentDeliveryJobResponse

domain.entity
  DocumentDeliveryJob

domain.enums
  DocumentDeliveryStatus
  DocumentSourceType
  DocumentRefreshPolicy

mapper
  DocumentDeliveryJobMapper
```

## 职责划分

### DocumentDeliveryController

负责 HTTP 边界。

它应该负责：

- 校验请求 DTO。
- 调用 `DocumentDeliveryService`。
- 返回创建、查询和下载响应。

它不应该负责：

- 直接调用钉钉 API。
- 直接读取本地文件，除非通过服务层提供的下载结果。
- 包含 zip 打包逻辑。

### DocumentDeliveryService

负责交付任务总编排。

它应该负责：

- 生成 `deliveryId`。
- 持久化 `document_delivery_job`。
- 启动异步交付流程。
- 推进交付任务经过解析、导出、打包、成功或失败等状态。
- 对外提供查询和下载能力。

### DocumentPathResolveService

负责来源路径解析。

第一版实现为 `DingtalkWikiDocumentPathResolveService`，内部复用：

- `WikiPathParser`
- `DingtalkWikiPathResolver`

它应该返回一个解析结果，至少包含：

- `sourceType`
- `workspaceName`
- `folderPath`
- 钉钉目录节点标识
- 规范化后的路径

### DingtalkMarkdownExportService

文档交付模块应复用现有钉钉导出模块，不重复实现导出逻辑。

现有钉钉导出模块继续负责：

- 收集钉钉文档。
- 判断文档是否需要导出。
- 下载并写入本地文件。
- 维护 `dingtalk_export_job`。
- 维护 `dingtalk_export_document`。
- 维护 `dingtalk_document_sync_state`。

### DocumentPackageService

负责交付包生成。

它应该负责：

- 查询某个导出任务下成功或跳过的文档。
- 收集每个文档的 `localPath`。
- 打包前确认本地路径存在。
- 在交付包目录下生成一个 zip，例如：

```text
<outputDirectory>/.packages/<deliveryId>.zip
```

- 保留 zip 内部的相对目录结构。
- 当部分文档失败时，在 zip 内增加失败清单。
- 返回交付包路径和文件大小。

## 数据持久化

新增 Flyway 迁移：

```sql
CREATE TABLE document_delivery_job (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    delivery_id VARCHAR(64) NOT NULL UNIQUE,
    source_type VARCHAR(64) NOT NULL,
    source_path VARCHAR(1024) NOT NULL,
    include_subfolders BOOLEAN NOT NULL DEFAULT TRUE,
    refresh_policy VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    export_job_id VARCHAR(64),
    package_path VARCHAR(1024),
    package_size_bytes BIGINT,
    total_docs INT NOT NULL DEFAULT 0,
    exported_docs INT NOT NULL DEFAULT 0,
    failed_docs INT NOT NULL DEFAULT 0,
    message VARCHAR(1024),
    error_code VARCHAR(128),
    error_message VARCHAR(1024),
    started_at DATETIME,
    finished_at DATETIME,
    expires_at DATETIME,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL
);

CREATE INDEX idx_document_delivery_status ON document_delivery_job (status);
CREATE INDEX idx_document_delivery_created_at ON document_delivery_job (created_at);
CREATE INDEX idx_document_delivery_export_job ON document_delivery_job (export_job_id);
```

## 执行流程

1. 外部调用方请求 `POST /api/document-deliveries`。
2. Controller 校验请求参数。
3. `DocumentDeliveryService` 创建 `document_delivery_job` 记录，状态为 `PENDING`。
4. Service 启动异步工作流。
5. 工作流将状态改为 `RESOLVING`。
6. 路径解析器校验来源路径，并确认钉钉 Wiki 目录存在。
7. 工作流将状态改为 `EXPORTING`。
8. 工作流调用现有钉钉导出服务。
9. 工作流等待导出任务进入 `SUCCESS`、`PARTIAL_SUCCESS` 或 `FAILED`。
10. 如果没有任何成功或跳过且本地可用的文档，交付任务标记为 `FAILED`。
11. 如果存在可打包文档，工作流将状态改为 `PACKAGING`。
12. 打包服务生成 zip 文件。
13. 交付任务更新 `packagePath`、`packageSizeBytes`、文档数量和状态 `SUCCESS`。
14. 外部调用方通过 `GET /api/document-deliveries/{deliveryId}/download` 下载 zip。

## 打包规则

打包这些文档状态：

- `SUCCESS`：本次任务成功导出的文档。
- `SKIPPED`：增量判断未变化，且本地文件已经存在的文档。

不打包这些状态：

- `FAILED`
- `PENDING`
- `RUNNING`

如果存在部分失败文档，zip 内增加一个自动生成的失败清单：

```text
_failed-documents.json
```

失败清单格式：

```json
{
  "failedDocuments": [
    {
      "docName": "文档A",
      "sourcePath": ["目录A", "文档A"],
      "errorCode": "DINGTALK_EXPORT_TIMEOUT",
      "errorMessage": "导出超时。"
    }
  ]
}
```

如果所有文档都失败，不生成 zip，交付任务标记为 `FAILED`。

## 刷新策略行为

### USE_CACHE

只使用同步状态或导出状态里已经记录的本地文件。

如果没有可用本地文件，任务失败，错误码为：

```text
DOCUMENT_DELIVERY_CACHE_MISSING
```

### REFRESH_IF_STALE

复用现有导出模块的增量判断能力。

远程未变化且本地存在的文档应进入 `SKIPPED`。
远程已变化或本地缺失的文档应重新导出。

### FORCE_REFRESH

即使同步状态显示文档未变化，也强制重新导出。

如果现有钉钉导出服务暂时还不支持该能力，第一版可以先接受枚举值，但返回：

```text
DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED
```

也可以把 `FORCE_REFRESH` 的具体实现放到后续开发计划。接口保留这个枚举，方便后续兼容扩展。

## 错误码

新增文档交付相关错误码：

- `DOCUMENT_DELIVERY_PATH_NOT_FOUND`
- `DOCUMENT_DELIVERY_CACHE_MISSING`
- `DOCUMENT_DELIVERY_EXPORT_FAILED`
- `DOCUMENT_DELIVERY_PACKAGE_FAILED`
- `DOCUMENT_DELIVERY_NOT_READY`
- `DOCUMENT_DELIVERY_PACKAGE_NOT_FOUND`
- `DOCUMENT_DELIVERY_EXPIRED`
- `DOCUMENT_DELIVERY_INVALID_STATUS`
- `DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED`

## 关键设计决定

### 使用异步交付

目录级交付会包含路径解析、远程导出、本地文件 IO 和 zip 生成。大目录下同步 HTTP 响应容易超时。第一版应沿用现有导出模块的异步任务风格。

### 交付模块和钉钉导出模块分离

现有钉钉模块负责同步和本地导出。文档交付模块负责对外交付、打包和下载。这样后续增加其他文档来源、分类或 RAG 入库时，不需要直接依赖钉钉 Controller。

### 对外接口保持通用

使用：

```http
/api/document-deliveries
```

而不是：

```http
/api/dingtalk/document-packages
```

第一版可以在内部默认来源为钉钉 Wiki，但模块形态要对未来其他文档来源开放。

## 验收标准

- 输入一个有效钉钉 Wiki 目录路径，可以创建交付任务。
- 当至少存在一个可打包文档时，交付任务最终进入 `SUCCESS`。
- 生成的 zip 包含成功和跳过文档对应的本地导出文件。
- 下载接口以 `application/zip` 返回文件流。
- 来源路径不存在时，返回明确业务错误。
- 交付包未完成时请求下载，返回 `DOCUMENT_DELIVERY_NOT_READY`。
- 部分文档导出失败时，只要存在成功或跳过文档，交付任务仍可成功。
- 全部文档导出失败时，交付任务进入 `FAILED`。
- 查询响应包含 deliveryId、状态、来源路径、来源类型、导出任务 id、文档数量、交付包路径、交付包大小和下载地址。
- 现有 `/api/dingtalk/markdown-exports` 行为保持不变。

## 测试计划

新增重点测试：

- 请求参数校验。
- Controller 创建、查询、下载行为。
- 路径不存在处理。
- 交付任务状态流转。
- 导出任务成功、部分成功、全部失败处理。
- 打包 `SUCCESS` 和 `SKIPPED` 文档。
- 失败文档清单生成。
- 交付包未完成时下载。
- 交付包路径缺失时下载。
- Mapper 和 Flyway 迁移覆盖。

验证命令：

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd test
```

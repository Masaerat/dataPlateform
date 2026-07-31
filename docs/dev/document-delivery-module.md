# 文档交付模块说明

本文档说明当前项目中的文档交付模块。该模块面向外部系统，负责根据调用方传入的目录路径，生成并提供可下载的文档交付包。

## 模块目标

文档交付模块解决的问题是：

```text
外部系统输入一个钉钉 Wiki 目录路径
系统确认路径存在
系统复用钉钉导出能力把目录下文档落到本地
系统把可用文档打包成 zip
外部系统通过下载接口获取 zip
```

第一版只支持钉钉 Wiki 来源，但对外接口使用通用路径：

```text
/api/document-deliveries
```

这样后续如果接入其他文档来源、Wiki 分类或 RAG 入库，不需要重写外部交付接口。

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

- `path`：必填，钉钉 Wiki 目录路径。
- `includeSubfolders`：选填，默认 `true`，表示是否包含子目录。
- `refreshPolicy`：选填，默认 `REFRESH_IF_STALE`。

当前刷新策略：

- `USE_CACHE`：预留策略，表示只使用已有本地文件。
- `REFRESH_IF_STALE`：第一版主流程，复用现有钉钉导出模块的增量判断。
- `FORCE_REFRESH`：第一版暂不支持，会返回 `DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED`。

响应示例：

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

响应示例：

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

成功时返回 zip 文件流：

```text
Content-Type: application/zip
Content-Disposition: attachment; filename="<deliveryId>.zip"
```

如果交付包尚未生成，返回：

```json
{
  "error": {
    "code": "DOCUMENT_DELIVERY_NOT_READY",
    "message": "文档交付包尚未准备完成。"
  }
}
```

## 状态流转

交付任务状态：

```text
PENDING
RESOLVING
EXPORTING
PACKAGING
SUCCESS
FAILED
EXPIRED
```

正常流转：

```text
PENDING -> RESOLVING -> EXPORTING -> PACKAGING -> SUCCESS
```

异常流转：

```text
RESOLVING -> FAILED
EXPORTING -> FAILED
PACKAGING -> FAILED
```

`EXPIRED` 第一版只是预留状态，暂未实现自动过期清理。

## 与钉钉导出模块的关系

文档交付模块不直接调用钉钉下载 API，也不重新实现导出逻辑。

职责边界：

- 钉钉导出模块负责：路径下文档收集、增量判断、远程导出、本地落盘、导出任务状态维护。
- 文档交付模块负责：接收外部交付请求、触发导出、等待导出完成、查询导出文档明细、生成 zip、提供下载。

核心调用关系：

```text
DocumentDeliveryController
  -> DocumentDeliveryService
    -> DocumentPathResolveService
    -> DingtalkMarkdownExportService
    -> DingtalkExportDocumentMapper
    -> DocumentPackageService
```

## 本地目录和配置

交付模块内部调用钉钉导出模块时，需要一个默认输出根目录。

配置项：

```yaml
dingtalk:
  export:
    delivery-output-directory: ${DOCUMENT_DELIVERY_OUTPUT_DIRECTORY:${java.io.tmpdir}/data-platform-document-delivery}
```

zip 交付包默认生成在：

```text
<delivery-output-directory>/.packages/<deliveryId>.zip
```

## 打包规则

打包这些导出文档状态：

- `SUCCESS`：本次成功导出的文档。
- `SKIPPED`：增量判断未变化，且本地文件已经存在的文档。

不打包这些状态：

- `FAILED`
- `PENDING`
- `RUNNING`

如果存在失败文档，zip 中会生成：

```text
_failed-documents.json
```

用于记录失败文档名称、来源路径、错误码和错误信息。

如果没有任何可打包文档，交付任务进入 `FAILED`。

## 常见错误码

- `DOCUMENT_DELIVERY_PATH_NOT_FOUND`：来源路径不存在。
- `DOCUMENT_DELIVERY_CACHE_MISSING`：缓存策略下没有可用本地文件。
- `DOCUMENT_DELIVERY_EXPORT_FAILED`：导出阶段失败。
- `DOCUMENT_DELIVERY_PACKAGE_FAILED`：打包阶段失败。
- `DOCUMENT_DELIVERY_NOT_READY`：交付包尚未准备完成。
- `DOCUMENT_DELIVERY_PACKAGE_NOT_FOUND`：交付包路径或文件不存在。
- `DOCUMENT_DELIVERY_EXPIRED`：交付包已过期。
- `DOCUMENT_DELIVERY_INVALID_STATUS`：交付任务状态不允许当前操作。
- `DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED`：第一版暂不支持的刷新策略。

## 测试命令

单独验证文档交付相关测试：

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd "-Dtest=DocumentDelivery*Tests,ZipDocumentPackageServiceTests,DingtalkWikiDocumentPathResolveServiceTests" test
```

全量验证：

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd test
```

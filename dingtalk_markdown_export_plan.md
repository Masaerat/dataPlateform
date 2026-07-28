# 钉钉知识库路径导出 Markdown 方案

## 1. 方案概述

实现一个后端导出接口：用户输入钉钉知识库名称和知识库内路径，服务端通过钉钉 OpenAPI 找到目标目录，递归导出目录下所有文档。

为保证图片不丢失，导出源格式固定使用 `docx`，再在本地转换为 `Markdown + assets`，最终返回一个 zip 包。

核心链路：

```text
知识库路径
 -> 定位 workspace/rootNodeId
 -> 递归查找目标 folder nodeId
 -> 递归收集文档 nodeId
 -> 钉钉导出 docx
 -> 下载 docx
 -> 本地转 README.md + assets/
 -> 打包 zip
```

## 2. 对外接口设计

### 2.1 创建导出任务

```http
POST /api/dingtalk/markdown-exports
```

请求体：

```json
{
  "operatorId": "IiSY5Biig631eySFZxh6EmLAiEiE",
  "workspaceName": "软件部_AI应用",
  "folderPath": ["AI应用", "06_项目管理", "AI代码审查平台", "版本资料", "V1.4"],
  "includeSubfolders": true
}
```

字段说明：

```text
operatorId         必填，钉钉用户 unionId
workspaceName      必填，知识库名称
folderPath         可选，知识库下的目录路径；空数组表示导出整个知识库
includeSubfolders  可选，默认 true，是否递归子目录
```

返回：

```json
{
  "jobId": "exp_20260728_001",
  "status": "PENDING"
}
```

### 2.2 查询导出任务

```http
GET /api/dingtalk/markdown-exports/{jobId}
```

返回：

```json
{
  "jobId": "exp_20260728_001",
  "status": "SUCCESS",
  "totalDocs": 3,
  "exportedDocs": 3,
  "failedDocs": 0,
  "downloadUrl": "/api/dingtalk/markdown-exports/exp_20260728_001/download"
}
```

任务状态：

```text
PENDING
RUNNING
SUCCESS
PARTIAL_SUCCESS
FAILED
```

### 2.3 下载导出结果

```http
GET /api/dingtalk/markdown-exports/{jobId}/download
```

返回 zip 文件。

### 2.4 统一错误格式

```json
{
  "error": {
    "code": "DINGTALK_NODE_NOT_FOUND",
    "message": "未找到路径节点：V1.4",
    "details": {
      "missingSegment": "V1.4"
    }
  }
}
```

常见错误码：

```text
DINGTALK_AUTH_FAILED          钉钉应用鉴权失败
DINGTALK_WORKSPACE_NOT_FOUND  找不到知识库
DINGTALK_NODE_NOT_FOUND       路径中某一层找不到
DINGTALK_PERMISSION_DENIED    operatorId 没有权限
DINGTALK_EXPORT_FAILED        文档导出失败
DOCX_CONVERT_FAILED           DOCX 转 Markdown 失败
```

## 3. 钉钉接口调用流程

### 3.1 获取 accessToken

```http
POST https://api.dingtalk.com/v1.0/oauth2/accessToken
```

请求体：

```json
{
  "appKey": "<服务端环境变量中的 appKey>",
  "appSecret": "<服务端环境变量中的 appSecret>"
}
```

返回取：

```text
accessToken
```

后续接口统一带 Header：

```http
x-acs-dingtalk-access-token: <accessToken>
```

### 3.2 获取知识库列表

```http
GET https://api.dingtalk.com/v2.0/wiki/workspaces
```

Query 参数：

```text
operatorId=<用户 unionId>       必填
maxResults=30                  可选
nextToken=<上一页 token>        可选
withPermissionRole=true        可选
```

处理方式：

```text
1. 遍历 workspaces
2. 找到 name == workspaceName 的知识库
3. 取 rootNodeId
4. 如果有 nextToken，继续翻页
```

### 3.3 按 folderPath 逐级定位目标目录

```http
GET https://api.dingtalk.com/v2.0/wiki/nodes
```

Query 参数：

```text
operatorId=<用户 unionId>        必填
parentNodeId=<父节点 nodeId>     必填
maxResults=50                   可选
nextToken=<上一页 token>         可选
withPermissionRole=true         可选
```

处理方式：

```text
1. 从 rootNodeId 开始
2. 查询当前父节点下的子节点
3. 用 node.name 匹配 folderPath 当前层
4. 找到后取 nodeId，进入下一层
5. 直到找到目标目录 nodeId
```

示例路径：

```text
软件部_AI应用 / AI应用 / 06_项目管理 / AI代码审查平台 / 版本资料 / V1.4
```

处理过程：

```text
workspaceName = 软件部_AI应用
folderPath = [
  "AI应用",
  "06_项目管理",
  "AI代码审查平台",
  "版本资料",
  "V1.4"
]
```

### 3.4 递归收集目标目录下所有文档

继续调用：

```http
GET https://api.dingtalk.com/v2.0/wiki/nodes
```

处理规则：

```text
type == FOLDER：如果 includeSubfolders=true，继续递归
type == FILE：记录文档 nodeId、name、path
```

分页规则：

```text
只要返回 nextToken，就继续请求下一页
```

### 3.5 提交 DOCX 导出任务

对每个文档调用：

```http
POST https://api.dingtalk.com/v2.0/doc/me/export/submit
```

请求体：

```json
{
  "dentryUuid": "<文档 nodeId>",
  "operatorId": "<用户 unionId>",
  "targetFormat": "docx"
}
```

返回取：

```text
taskId
downloadUrl 可选
```

### 3.6 查询导出任务

```http
GET https://api.dingtalk.com/v2.0/doc/me/export/task/query
```

Query 参数：

```text
operatorId=<用户 unionId>   必填
taskId=<导出任务 id>        必填
```

处理方式：

```text
1. 轮询任务状态
2. status == success 时取 downloadUrl
3. 下载 docx 文件
4. 失败则记录该文档失败原因
```

## 4. 本地转换规则

DOCX 下载完成后，本地转换为 Markdown + assets。

处理流程：

```text
1. 解压 docx
2. 读取 word/document.xml
3. 读取 word/_rels/document.xml.rels
4. 按文档顺序解析段落、标题、表格、图片
5. 图片从 word/media/ 提取到 assets/
6. Markdown 图片引用改为 assets/image-xx.png
7. 每个文档生成 README.md、assets/、manifest.json
```

输出结构：

```text
export-result.zip
  软件部_AI应用/
    AI应用/
      06_项目管理/
        AI代码审查平台/
          版本资料/
            V1.4/
              文档A/
                README.md
                manifest.json
                assets/
                  image-01.png
                  image-02.png
              文档B/
                README.md
                manifest.json
                assets/
```

单文档 manifest 示例：

```json
{
  "docName": "03.验收报告-v1.4.0",
  "dentryUuid": "xxx",
  "sourceExportFormat": "docx",
  "outputFormat": "markdown-assets",
  "status": "SUCCESS",
  "imagesExtracted": 2,
  "images": [
    {
      "docxPath": "word/media/image1.png",
      "localPath": "assets/image-01.png"
    },
    {
      "docxPath": "word/media/image2.png",
      "localPath": "assets/image-02.png"
    }
  ]
}
```

全局 manifest 示例：

```json
{
  "workspaceName": "软件部_AI应用",
  "folderPath": ["AI应用", "06_项目管理", "AI代码审查平台", "版本资料", "V1.4"],
  "sourceExportFormat": "docx",
  "outputFormat": "markdown-assets",
  "totalDocs": 3,
  "exportedDocs": 3,
  "failedDocs": 0
}
```

## 5. 测试计划

必须覆盖：

```text
1. 输入完整路径，只导出 V1.4 下文档
2. folderPath 为空数组，导出整个知识库
3. includeSubfolders=true，递归导出多层子目录
4. includeSubfolders=false，只导出当前目录直属文档
5. 路径中某一层不存在，返回 DINGTALK_NODE_NOT_FOUND
6. operatorId 无权限，返回 DINGTALK_PERMISSION_DENIED
7. 钉钉导出任务失败，单文档记录失败，整体 PARTIAL_SUCCESS
8. docx 中包含图片，转换后 assets/ 有图片且 README.md 引用本地路径
9. docx 中无图片，正常生成 README.md
10. 多页节点列表，正确处理 nextToken
```

验收标准：

```text
1. 最终 zip 中每个文档都有 README.md
2. 图片不再引用 /core/api/resources/img/...
3. README.md 中图片全部引用 assets/ 下的本地文件
4. manifest 能说明每个文档导出是否成功
5. 任何失败都不会静默吞掉
```

## 6. 默认约束和假设

```text
1. 不使用钉钉 markdown 直出作为最终方案
2. 钉钉导出源格式固定为 docx
3. 最终交付格式固定为 Markdown + assets zip
4. appKey/appSecret 只放服务端环境变量，不允许前端传入
5. operatorId 由调用方传入，表示以哪个用户权限访问知识库
6. 文件夹和文档名写入本地路径前必须做非法字符清理
7. 文档导出并发需要限流，默认 3 个文档并发导出
8. 单个文档失败不影响其他文档，最终状态用 PARTIAL_SUCCESS 表示
```


# 数据中台项目大纲

## 1. 项目定位

本项目一期建设一个面向钉钉知识库的文档同步与标签检索服务。服务部署在服务器上，定时抓取钉钉文档到本地，转换为可长期保存和访问的 Markdown 文档，并通过标签接口返回相关文档。

一期目标是把文档资产沉淀、分类和查询链路做稳，不做 RAG、向量检索和复杂后台权限。

## 2. 一期核心链路

```text
钉钉知识库
 -> 定时同步或手动触发同步
 -> 获取知识库目录树和文档节点
 -> 导出 DOCX
 -> 下载到服务器
 -> 转换为 Markdown + assets
 -> 保存到服务器本地文件目录
 -> 写入 MySQL 文档索引
 -> 根据钉钉目录自动生成标签
 -> 保留人工维护标签
 -> 对外接口按标签返回文档
```

## 3. 技术栈

后端采用 Java 21、Spring Boot、Spring Web、MyBatis、MySQL、Flyway、Spring Scheduler。项目使用本机 Apache Maven 构建，不使用 Maven Wrapper。

后台管理后续采用 Vue 3、Vite、TypeScript、Element Plus。前端不在一期第一步实现，但后端接口会提前按后台管理场景设计。

部署采用 Docker Compose 管理 MySQL 和服务。文档文件存储在服务器挂载目录，例如 `/data/wiki-docs`。

## 4. 工程结构

项目采用前后端分离结构：

```text
data-platform-server   Spring Boot 后端服务
data-platform-admin    Vue 后台管理前端
```

后端采用标准 SpringMVC 三层结构：

```text
controller -> service -> service.impl -> mapper -> MySQL
```

后端主要包：

```text
controller    HTTP 接口层
service       业务接口层
service.impl  业务实现层
mapper        MyBatis 数据访问层
entity        数据库实体
dto           请求对象
vo            返回对象
enums         枚举
util          工具类
common        通用结果和异常
config        框架配置
```

## 5. 模块边界

### DingTalk Connector

负责钉钉鉴权、知识库列表、目录节点查询、DOCX 导出任务提交、导出任务轮询和文件下载。

### Sync Engine

负责同步任务编排，包括手动触发、定时触发、任务状态、失败记录、并发限制和部分成功处理。

### Document Converter

负责将 DOCX 转为 Markdown + assets。图片必须落到文档目录下的 `assets/`，Markdown 中不得引用钉钉临时资源地址。

### Document Store

负责服务器本地文件落盘。每个文档独立目录，保存原始 DOCX、README.md、assets 和 manifest 信息。

### Wiki Index

负责 MySQL 中的文档、文件、标签、同步任务和日志数据。查询接口只读索引，不直接扫描本地文件目录。

### Wiki API

负责对外提供标签列表、文档查询、文档详情、文档内容和人工标签维护接口。

## 6. 标签策略

标签分为自动标签和人工标签。

自动标签来源于钉钉知识库目录路径。同步时，系统根据目录层级生成标签，并刷新该文档的自动标签。

人工标签通过接口维护。同步时不得删除或覆盖人工标签。

标签来源使用以下枚举：

```text
AUTO    系统根据钉钉目录自动生成
MANUAL  人工补充或修改
```

查询时默认不区分标签来源，命中任意标签即可返回文档。

## 7. 核心接口

```http
POST /api/sync/dingtalk/wiki/run
GET  /api/sync/jobs/{jobId}

GET  /api/wiki/tags
GET  /api/wiki/docs?tags=AI应用,项目管理
GET  /api/wiki/docs/{docId}
GET  /api/wiki/docs/{docId}/content
PUT  /api/wiki/docs/{docId}/tags
```

## 8. 数据库表

```text
wiki_document        文档主表
wiki_document_file   文档本地文件信息
wiki_tag             标签字典
wiki_document_tag    文档标签关系
wiki_sync_job        同步任务
wiki_sync_log        同步日志和失败原因
```

## 9. 一期不做

一期不做 RAG、向量库、全文搜索、复杂权限系统、正式后台页面、对象存储和微服务拆分。

这些能力在后续阶段扩展：

```text
后台管理 -> 基于现有 Wiki API 增加 Vue 管理端
RAG -> 基于 wiki_document 和标签元数据增加向量索引
对象存储 -> 将 Document Store 从本地磁盘替换为 MinIO/OSS
权限系统 -> 增加接口调用方、文档空间和标签权限控制
```

## 10. 项目护栏

任何新增功能都必须服务于以下目标之一：

```text
提升钉钉文档同步稳定性
提升文档本地可访问性
提升标签分类和人工修正能力
提升对外文档查询接口可用性
为后续后台管理或 RAG 保留清晰扩展点
```

不满足以上目标的功能默认不进入一期。

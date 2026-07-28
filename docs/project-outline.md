# 数据中台项目统一大纲

## 1. 项目定位

本项目是一个面向钉钉知识库的数据中台服务。第一期聚焦文档同步、文档本地化存储、标签分类和标签查询接口。

服务部署在服务器上，定时或手动同步钉钉知识库文档到本地，将文档转换为 Markdown + assets，写入 MySQL 元数据索引，并通过接口按标签返回相关文档。

第一期不做 RAG、向量库、全文搜索、复杂权限系统和完整后台页面。后续后台管理和 RAG 基于当前元数据结构继续扩展。

## 2. 总体架构

项目采用前后端分离结构：

```text
dataPlateform/
  data-platform-server/    Spring Boot 后端服务
  data-platform-admin/     Vue 后台管理前端
  docs/                    项目统一大纲
  scripts/                 本地初始化脚本
  docker-compose.yml       后续部署参考
```

后端采用标准 SpringMVC 三层结构：

```text
Controller -> Service -> Mapper -> MySQL
```

后端包结构：

```text
com.example.dataplatform
  controller/        HTTP 接口层
  service/           业务接口层
  service/impl/      业务实现层
  mapper/            MyBatis 数据访问层
  entity/            数据库实体
  dto/               请求对象
  vo/                返回对象
  enums/             枚举
  util/              工具类
  common/            通用结果、异常
  config/            框架配置
```

## 3. 核心链路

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

## 4. 技术栈

后端：

```text
JDK: 21
Apache Maven: 3.8.6 或 3.9.x
Spring Boot: 3.5.16
Spring Web MVC
MyBatis Spring Boot Starter: 3.0.5
MySQL: 8.0.x 或 8.4.x
Flyway
Knife4j: 4.5.0
Lombok
```

前端后台：

```text
Vue 3
Vite
TypeScript
Element Plus
Pinia
Vue Router
Axios
```

部署：

```text
服务器本地文件存储
MySQL 元数据索引
docker-compose.yml 作为后续部署参考
```

## 5. 后端模块

### DingTalk Connector

负责钉钉鉴权、知识库列表、目录节点查询、DOCX 导出任务提交、任务轮询和文件下载。

### Sync Engine

负责任务编排，包括手动触发、定时触发、任务状态、失败记录、并发限制和部分成功处理。

### Document Converter

负责将 DOCX 转换为 Markdown + assets。图片必须落到文档目录下的 `assets/`，Markdown 中不得引用钉钉临时资源地址。

### Document Store

负责服务器本地文件落盘。每个文档独立目录，保存原始 DOCX、README.md、assets 和 manifest 信息。

### Wiki Index

负责 MySQL 中的文档、文件、标签、同步任务和日志数据。查询接口只读数据库索引，不直接扫描本地文件目录。

### Wiki API

负责对外提供标签列表、文档查询、文档详情、文档内容和人工标签维护接口。

## 6. 标签策略

标签分为自动标签和人工标签：

```text
AUTO    系统根据钉钉目录自动生成
MANUAL  人工补充或修改
```

自动标签来源于钉钉知识库目录路径。同步时刷新自动标签。

人工标签通过接口维护。同步时不得删除或覆盖人工标签。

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

接口文档使用 Knife4j：

```text
http://localhost:8080/doc.html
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

## 9. 本地开发

本地开发不依赖 Docker。先安装并启动本机 MySQL 8，然后执行：

```powershell
mysql -uroot -p < scripts/database/init-local-mysql.sql
cd data-platform-server
mvn spring-boot:run
```

测试：

```powershell
cd data-platform-server
mvn test
```

默认本地配置：

```text
DB_URL=jdbc:mysql://localhost:3306/data_platform
DB_USERNAME=root
DB_PASSWORD=root
SPRING_PROFILES_ACTIVE=local
```

## 10. 项目边界

第一期只做：

```text
钉钉文档同步
本地 Markdown + assets 文件存储
MySQL 文档元数据索引
自动标签和人工标签
按标签查询文档接口
Knife4j 接口文档
```

第一期不做：

```text
RAG
向量库
全文搜索
复杂权限系统
正式后台页面
对象存储
微服务拆分
```

后续扩展：

```text
后台管理 -> 基于现有 Wiki API 增加 Vue 管理端
RAG -> 基于 Markdown 内容和标签元数据增加向量索引
对象存储 -> 将 Document Store 替换为 MinIO/OSS
权限系统 -> 增加接口调用方、文档空间和标签权限控制
```

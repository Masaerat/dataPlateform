# Data Platform

面向钉钉知识库的文档同步与标签检索服务。

一期目标是将钉钉文档定时同步到服务器本地，转换为 Markdown + assets，写入 MySQL 元数据索引，并通过标签查询接口返回相关文档。

## Project Structure

```text
dataPlateform/
  docs/                    项目级文档、设计和计划
  data-platform-server/    Spring Boot 后端服务
  deploy/                  部署配置
```

后续后台管理前端建议放在：

```text
data-platform-admin/
```

## Backend

```powershell
cd data-platform-server
.\mvnw.cmd test
.\mvnw.cmd spring-boot:run
```

## Local MySQL

```powershell
docker compose -f deploy/docker-compose.yml up -d
```

## Documents

- 项目大纲：`docs/architecture/data-platform-outline.md`
- 钉钉导出方案：`docs/architecture/dingtalk-markdown-export-plan.md`
- 一期设计：`docs/specs/2026-07-28-data-platform-wiki-sync-design.md`
- 实现计划：`docs/plans/2026-07-28-data-platform-wiki-sync.md`

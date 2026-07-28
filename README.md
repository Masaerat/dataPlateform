# Data Platform

面向钉钉知识库的文档同步与标签检索服务。

一期目标是将钉钉文档定时同步到服务器本地，转换为 Markdown + assets，写入 MySQL 元数据索引，并通过标签查询接口返回相关文档。

## Project Structure

```text
dataPlateform/
  docs/                    项目级文档、设计、计划和本地开发说明
  data-platform-server/    Spring Boot 后端服务
  deploy/                  后续服务器部署配置
  scripts/                 本地初始化脚本
```

后续后台管理前端建议放在：

```text
data-platform-admin/
```

## Local Development

本地开发不依赖 Docker。先安装并启动本机 MySQL 8，然后执行：

```powershell
mysql -uroot -p < scripts/database/init-local-mysql.sql
cd data-platform-server
.\mvnw.cmd spring-boot:run
```

默认本地连接信息：

```text
DB_URL=jdbc:mysql://localhost:3306/data_platform
DB_USERNAME=root
DB_PASSWORD=root
SPRING_PROFILES_ACTIVE=local
```

如需修改，使用环境变量覆盖即可。

## Test

```powershell
cd data-platform-server
.\mvnw.cmd test
```

## API Docs

启动后访问 Knife4j：

```text
http://localhost:8080/doc.html
```

OpenAPI JSON：

```text
http://localhost:8080/v3/api-docs
```

## Documents

- 项目大纲：`docs/architecture/data-platform-outline.md`
- 钉钉导出方案：`docs/architecture/dingtalk-markdown-export-plan.md`
- 一期设计：`docs/specs/2026-07-28-data-platform-wiki-sync-design.md`
- 实现计划：`docs/plans/2026-07-28-data-platform-wiki-sync.md`
- 本地开发：`docs/setup/local-development.md`

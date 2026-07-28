# Data Platform

面向钉钉知识库的文档同步与标签检索服务。

一期目标是将钉钉文档定时同步到服务器本地，转换为 Markdown + assets，写入 MySQL 元数据索引，并通过标签查询接口返回相关文档。

## Project Structure

```text
dataPlateform/
  docs/                    项目级文档、设计、计划和本地开发说明
  data-platform-server/    Spring Boot 后端服务
  data-platform-admin/     Vue 后台管理前端
  deploy/                  后续服务器部署配置
  scripts/                 本地初始化脚本
```

后端采用标准 SpringMVC 三层结构：

```text
controller -> service -> service.impl -> mapper -> MySQL
```

主要包结构：

```text
com.example.dataplatform
  controller/        Web Controller 层
  service/           Service 接口
  service/impl/      Service 实现
  mapper/            MyBatis Mapper
  entity/            数据库实体
  dto/               请求对象
  vo/                返回对象
  enums/             枚举
  util/              工具类
  common/            通用结果、异常
  config/            框架配置
```

## Local Development

本地开发不依赖 Docker。先安装并启动本机 MySQL 8，然后执行：

```powershell
mysql -uroot -p < scripts/database/init-local-mysql.sql
cd data-platform-server
mvn spring-boot:run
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
mvn test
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

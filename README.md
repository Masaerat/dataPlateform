# Data Platform

面向外部系统的钉钉知识库文档交付后端。系统可异步导出指定 Wiki 路径，将文档及附件写入本地不可变缓存，再生成有鉴权、租户隔离、幂等和有效期控制的 ZIP 交付包。

## 当前能力

- 钉钉 Wiki 路径解析、递归收集、增量导出和任务进度查询。
- Markdown、DOCX 图片、引用文档及受控远程附件本地化。
- 文档交付客户端鉴权、路径授权、请求幂等和数据隔离。
- ZIP 原子发布、大小限制、过期清理和应用重启任务对账。
- Knife4j/OpenAPI 接口浏览以及单元、集成、架构和容量测试。

## 快速开始

要求：JDK 21、Maven 3.8.6 或 3.9.x、MySQL 8.x。

```powershell
cmd /c "mysql -uroot -p < scripts\database\init-local-mysql.sql"
mvn spring-boot:run
```

数据库连接默认读取 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD`，未设置时使用 `application.yml` 中的本地开发默认值。真实钉钉调用还必须配置钉钉凭证、操作人、下载域名允许列表和交付输出目录，详见对应模块文档。

应用默认监听 `http://localhost:8080`：

- Knife4j：`http://localhost:8080/doc.html`
- OpenAPI JSON：`http://localhost:8080/v3/api-docs`

运行测试：

```powershell
mvn test
```

## 文档

- [AI 项目事实文档](docs/PROJECT_CONTEXT.md)：供 Codex 恢复项目状态、约束和下一步。
- [钉钉文档导出模块](docs/modules/01-dingtalk-export.md)：Wiki 发现、导出、转换、缓存、下载安全与进度。
- [文档交付模块](docs/modules/02-document-delivery.md)：客户端鉴权、路径授权、幂等、编排、ZIP、下载与生命周期。

`PROJECT_CONTEXT.md` 只保存精炼事实。每份模块文档同时维护当前实现和有价值的 Task 实现记录；变更产品目标、模块职责、接口、表、配置、安全边界或测试方法时，应在同一 Task 内同步更新受影响文档。

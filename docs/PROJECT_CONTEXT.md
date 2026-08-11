# 项目事实文档

> 只供 Codex 在新会话、上下文压缩或任务切换后恢复准确状态。保持精炼；实现细节与历史原因放到对应模块开发者文档。

## 产品目标

- 目标用户：通过后端接口获取钉钉知识库离线文档包的内部系统，以及维护该链路的后端开发者。
- 解决的问题：统一处理钉钉 Wiki 定时同步、路径定位、异步导出、内容本地化、增量缓存、安全下载、客户端隔离和 ZIP 交付。
- 最终效果：系统能按指定时段自动同步 Wiki；已授权调用方也能提交 Wiki 路径，轮询异步任务，并在有效期内下载可离线使用的 ZIP。
- 当前 MVP：来源仅支持 `DINGTALK_WIKI`，刷新策略仅开放 `REFRESH_IF_STALE`；定时同步由部署配置驱动且默认关闭，同时保留底层导出 API 和外部交付 API。
- 明确非目标：前端、全文检索/RAG、多文档来源、对象存储、分布式队列、任务取消/续跑、`USE_CACHE` 和 `FORCE_REFRESH`。
- 完成标准：客户端能创建、查询和下载自己的任务；越权、幂等冲突、过期、超限、危险路径和不安全下载均有确定行为；自动测试通过。

## 约束与规模

- 环境：JDK 21、Maven 3.8.6/3.9.x、Spring Boot 3.5.16、MySQL 8.x，默认端口 `8080`；无 Maven Wrapper。
- 存储与执行：任务状态在 MySQL，缓存和 ZIP 在本地文件系统，异步任务在当前 JVM 的有界线程池执行。
- 默认容量：每个交付最多 1000 篇文档，ZIP 最多 1 GiB，单附件最多 100 MiB。
- 默认并发：导出 Job 2，单文档导出 3，交付编排 2；每个线程池队列 1000。
- 默认超时：连接 10 秒、读取 120 秒、远端导出轮询 300 秒、单文档 600 秒、Job 7200 秒；临时错误最多重试 2 次。
- 安全：秘密不得进入 Git 或日志；交付 API 必须鉴权和校验路径授权；远程下载只允许 HTTPS、允许列表主机和公网 DNS；文件与 ZIP 路径不得逃逸受管目录。

## 架构事实

- 技术栈：Spring MVC、Jakarta Validation、MyBatis、Flyway、MySQL、Apache HttpClient 5、Springdoc/Knife4j、Lombok、JUnit 5、H2。
- 大模块：`scheduledsync` 负责按时创建同步 Job；`dingtalk` 负责把远端 Wiki 变成本地缓存；`documentdelivery` 负责把缓存安全交付给外部客户端。
- 依赖方向：`scheduledsync` 和 `documentdelivery` 都调用 `dingtalk`；`dingtalk` 不反向依赖两者。模块内部保持 Controller/Scheduler -> Service/编排 -> Mapper/组件/外部 Client。
- 关键决策：客户端级数据隔离；幂等唯一键 `(client_id,idempotency_key)`；文档缓存通过 staging 原子发布；ZIP 只读取受信导出记录并限制路径和大小；单实例启动时统一终结上一 JVM 遗留的活动导出 Job 和文档。
- 扩展边界：`DingtalkClient`、`DocumentPathResolveService`、`DocumentPackageService` 分别隔离外部 API、来源解析和打包实现。

## 模块与文档地图

| 大模块 | 职责 | 当前状态 | 依赖 | 开发者文档 | 下一步 |
| --- | --- | --- | --- | --- | --- |
| 钉钉文档导出 | 路径发现、收集、导出、转换、增量缓存、安全下载、进度和启动恢复 | 已实现；自动测试覆盖，真实租户待验收 | 钉钉 OpenAPI、MyBatis、本地文件 | `docs/modules/01-dingtalk-export.md` | 真实租户联调与生产容量基线 |
| 文档交付 | 客户端鉴权、路径授权、幂等、导出编排、ZIP、下载、清理和恢复 | 已实现；自动测试覆盖，真实客户端待验收 | 钉钉导出模块、MyBatis、本地文件 | `docs/modules/02-document-delivery.md` | 真实客户端端到端验收 |
| 定时同步 | Cron/时区触发、多 Wiki 路径提交、近期活跃 Job 去重和失败隔离 | 配置驱动 MVP 已实现；真实时钟和租户待验收 | Spring 调度、钉钉导出模块、Job Mapper | `docs/modules/03-scheduled-sync.md` | 真实环境定时触发验收 |

共享 `common`、`component` 和 `config` 不是独立业务大模块；其实现按主要使用方记录在上述三份文档中。

## 当前工作

- 当前里程碑：定时同步、导出启动恢复和知识库可读目录镜像已完成实现，等待真实环境验收。
- 当前 Task：2026-08-10 在保留不可变缓存的基础上发布 `exported` 可读镜像，并保护重叠定时路径。
- 所属大模块：钉钉文档导出与定时同步。
- 验收标准：缓存和 `local_path` 不变；`exported` 按知识库目录展示 `SUCCESS/SKIPPED` 文档；子目录任务不覆盖兄弟目录；失败记录进入脱敏报告；重叠定时路径不重复提交。
- 允许范围：新增可读快照发布器、编排接入、路径重叠保护、临时目录自动化测试和模块文档；未调用真实钉钉、修改真实 MySQL 或操作桌面输出。
- 明确不做：不恢复钉钉空目录、不清理输出根目录中的历史旧文件夹、不改变规范缓存和 ZIP 交付来源、不支持多实例任务所有权。
- 当前已完成：业务代码已具备配置驱动定时同步、导出、不可变缓存、可读目录镜像、导出启动恢复、鉴权、授权、隔离、幂等、ZIP 安全、容量限制、过期清理和交付启动恢复。
- 当前验证结果：2026-08-10 使用 Java 21 和 Maven 3.9.9 运行 `mvn test`，共 189 个测试，188 通过、0 失败、0 错误、1 个容量 smoke 默认跳过。
- 必须保持：客户端隔离、幂等唯一性、路径授权、安全下载、不可变缓存、ZIP 路径边界、大小限制、过期语义和错误脱敏。
- 下一步：在隔离 Wiki 运行一次真实导出，核对 `cache`、`exported`、数据库状态和 `_export-report.json`，再恢复正式 Cron。
- 前置条件：有效钉钉测试租户、正确权限和下载域名、已配置的交付客户端、可写受管目录。

## 已完成 Task 索引

| Task | 所属模块 | 完成结果 | 验证状态 | 详细记录 |
| --- | --- | --- | --- | --- |
| 2026-07-28 导出 MVP | 钉钉文档导出 | 打通 Wiki 到本地文档的异步导出闭环 | 当前回归测试通过 | `docs/modules/01-dingtalk-export.md` |
| 2026-07-30 增量、超时与日志 | 钉钉文档导出 | 增加增量复用、失败隔离、超时重试和安全日志 | 当前回归测试通过 | `docs/modules/01-dingtalk-export.md` |
| 2026-08-04/05 缓存与下载安全 | 钉钉文档导出 | 原子发布不可变缓存并加固远程下载 | 当前回归测试通过 | `docs/modules/01-dingtalk-export.md` |
| 2026-07-31 交付 MVP | 文档交付 | 打通创建、导出、打包、查询和下载 | 当前回归测试通过 | `docs/modules/02-document-delivery.md` |
| 2026-08-04 API、ZIP 与恢复加固 | 文档交付 | 收紧契约、阻止 ZIP 路径逃逸并终结中断任务 | 当前回归测试通过 | `docs/modules/02-document-delivery.md` |
| 2026-08-05 隔离、幂等与生命周期 | 文档交付 | 增加客户端隔离、重复请求复用、容量和过期清理 | 当前回归测试通过 | `docs/modules/02-document-delivery.md` |
| 2026-08-06 模块化文档重建 | 钉钉导出、文档交付 | AI 文档精炼，开发者资料改为一大模块一文档 | 172 通过、1 跳过，文档静态检查通过 | `docs/modules/01-dingtalk-export.md`、`docs/modules/02-document-delivery.md` |
| 2026-08-06 仓库目录清理 | 项目级 | 删除空目录、旧工具缓存、JVM 崩溃日志、构建产物和多余 `.gitkeep`，保留 IDE、源码、脚本及运行资源 | `mvn clean` 和目录检查通过 | 本文“当前工作” |
| 2026-08-06 定时同步 MVP | 定时同步、钉钉导出 | 配置 Cron/时区/多路径自动创建增量导出 Job，跳过近期活跃任务并隔离路径失败 | 178 通过、1 跳过 | `docs/modules/03-scheduled-sync.md`、`docs/modules/01-dingtalk-export.md` |
| 2026-08-07 钉钉导出中断恢复 | 钉钉导出、定时同步 | 启动时事务性终结上一 JVM 遗留的活动 Job/文档，使定时活跃去重只看到本次进程的真实活动任务 | 181 通过、1 跳过 | `docs/modules/01-dingtalk-export.md`、`docs/modules/03-scheduled-sync.md` |
| 2026-08-10 知识库可读目录镜像 | 钉钉导出、定时同步 | 保留不可变缓存并发布按知识库层级组织的 `exported` 快照，折叠重叠定时路径 | 188 通过、1 跳过 | `docs/modules/01-dingtalk-export.md`、`docs/modules/03-scheduled-sync.md` |

## 用户决定

| 决定 | 结论 | 原因与约束 |
| --- | --- | --- |
| 文档结构 | AI 文档一份；开发者文档按两个业务大模块拆分 | 避免聚合手册混杂模块内部细节 |
| 文档语言 | 中文；代码、配置、状态和表名保留英文 | 便于新人理解并能直接搜索源码 |
| 当前来源与策略 | `DINGTALK_WIKI` + `REFRESH_IF_STALE` | 其他枚举值尚未实现 |
| 当前存储 | MySQL 状态 + 本地文件 | 与现有缓存、打包和清理实现一致 |
| 定时同步首版 | Spring 配置驱动，默认关闭 | 符合当前单实例模型，避免提前引入计划表和分布式调度 |
| 导出重启恢复 | 启动时终结旧活动状态，不续跑 | 进程内线程池无法恢复原 Future；明确失败比长期假活跃更可靠 |

## 风险与技术债

| 项目 | 影响 | 状态 | 建议动作 |
| --- | --- | --- | --- |
| 进程内异步任务 | 重启不能续跑；启动恢复会把上一 JVM 遗留活动任务立即标为中断失败 | 已实现失败恢复，仍不支持续跑 | 高可用需求明确后引入持久化队列和幂等 Worker |
| 本地文件存储 | 多实例不能天然共享缓存和 ZIP | 单实例模型 | 扩容前评估共享存储或对象存储 |
| 底层导出 API 无客户端鉴权 | 生产直接暴露会绕过交付层权限 | 已知风险 | 通过网络边界限制或增加专用鉴权 |
| 阻塞式交付轮询 | 高并发时长期占用交付线程 | 无生产基线 | 压测后评估事件驱动推进 |
| 缺少生产可观测性 | 无健康检查、指标、追踪和告警闭环 | 未实现 | 上线前按环境补齐 |
| 外部依赖未真实验收 | 测试不能证明租户权限、下载域名和网络行为 | 待人工验证 | 在隔离 Wiki 执行端到端验收 |
| 定时同步仅适合单实例 | 多实例同时到点时，查询和插入之间存在重复 Job 窗口 | MVP 限制 | 多实例部署前引入数据库抢占或持久化调度器 |
| 导出启动恢复仅适合单实例 | 新实例会把共享数据库中启动边界前的活动 Job 视为上一 JVM 遗留任务，可能误伤其他仍存活实例 | 明确部署约束 | 多实例部署前增加实例所有权、心跳和抢占协议 |
| 定时计划由配置管理 | 修改需重启，停机错过不补跑，无独立运行历史和告警 | MVP 限制 | 出现在线管理或审计需求后增加计划/运行表与管理 API |

## 验证状态

- 最近通过：2026-08-10 使用 Java 21 和 Maven 3.9.9 运行 `mvn test`，共 189 个测试，188 通过、0 失败、0 错误、1 个容量 smoke 跳过。
- 容量命令：`mvn -Dsmoke.enabled=true -Dsmoke.doc-count=1000 -Dtest=DingtalkExportCapacitySmokeTests test`。
- 尚未验证：真实钉钉端到端、生产 MySQL 与磁盘、多实例并发、真实网络故障、生产性能基线。
- 人工验收：仓库中没有可证明已经完成的真实环境验收记录。

## 恢复上下文时必须读取

- 入口：`README.md`、`pom.xml`、`src/main/resources/application.yml`。
- 当前 Task 文档：`docs/modules/01-dingtalk-export.md`、`docs/modules/03-scheduled-sync.md`；交付链路见 `docs/modules/02-document-delivery.md`。
- 关键代码：`ReadableDocumentSnapshotPublisher`、`DingtalkMarkdownExportServiceImpl`、`DingtalkScheduledSyncService`、`DingtalkExportRecoveryService`、`DingtalkDocumentExportWorker`、`DocumentDeliveryServiceImpl`。
- 数据：`src/main/resources/db/migration/V1__*.sql` 至 `V9__*.sql`、`src/main/resources/mapper/*.xml`。
- 测试：`src/test/java/com/example/dataplatform`。
- 下一步前确认：用户提供真实环境后再执行外部调用，不使用历史凭证，不擅自改变模块边界或持久化契约。

## 2026-08-10 可读目录镜像事实

- 当前导出同时维护两种本地视图：`cache` 是不可变规范缓存，数据库 `local_path` 和 ZIP 交付继续读取它；`exported` 是按钉钉知识库层级组织、供人工浏览的最新快照。
- `exported/<workspace>` 支持多个知识库；子目录 Job 只替换自己的子树。`SUCCESS` 与增量 `SKIPPED` 文档进入镜像，失败文档省略并写入范围根目录 `_export-report.json`。
- 发布器校验缓存边界、manifest、符号链接和目标路径，使用工作区锁、完整 staging、旧快照备份及失败恢复。它不删除输出根目录下历史遗留的旧可读目录。
- 定时配置中的祖先/后代重叠路径会保留祖先并跳过冗余后代；比较按完整路径段进行，不会把 `A/1` 当成 `A/10` 的祖先。
- 当前限制：空钉钉目录未被持久化，无法出现在 `exported`；真实钉钉、生产 MySQL 和桌面输出仍需人工端到端验收。
- 自动化验证：2026-08-10 使用 Java 21、Maven 3.9.9 执行全量 `mvn test`，共 189 个测试，188 通过、0 失败、0 错误、1 个容量 smoke 默认跳过。
- 关键代码：`ReadableDocumentSnapshotPublisher`、`DingtalkMarkdownExportServiceImpl`、`DingtalkScheduledSyncService`。关键测试：`ReadableDocumentSnapshotPublisherTests`、`DingtalkMarkdownExportServiceImplTests`、`DingtalkScheduledSyncServiceTests`。

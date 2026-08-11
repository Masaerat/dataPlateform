# 钉钉文档定时同步模块开发者文档

> 面向第一次接手项目的开发者。本文只展开“定时触发同步”内部实现；Wiki 解析、远端导出、增量缓存和文档转换见 [钉钉文档导出模块](01-dingtalk-export.md)。

## 1. 先用一句话讲明白

这个模块按配置好的时间自动为一个或多个钉钉 Wiki 路径创建同步任务，让服务器不需要人工调用接口，也能每天把最新文档同步到本地缓存。

## 2. 它在整个项目中的位置

```text
运维配置同步时间和 Wiki 路径 -> [定时同步模块] -> 钉钉文档导出模块 -> 本地不可变缓存 -> 文档交付模块按需生成 ZIP
```

定时同步模块位于业务链路最前面，只决定“什么时候同步哪些路径”。到达触发时间后，它复用 `DingtalkMarkdownExportService` 创建普通导出 Job；后续路径发现、远端下载、增量判断和缓存发布都由导出模块负责。因此，手动创建和定时创建的 Job 使用相同表、状态、日志和查询接口。

应用重启时，导出模块会在启动阶段终结上一 JVM 遗留的活动 Job。定时同步仍保留近期活跃去重，但恢复完成后，旧进程留下的假活动状态不会继续阻塞下一次 Cron。

## 3. 职责和边界

### 3.1 负责什么

- 使用 Spring Cron 表达式和明确时区，在每天指定时间触发同步。
- 从配置读取多个 Wiki 路径，去掉空白、首尾空格和同一轮中的重复路径。
- 查询同一路径近期是否已有 `PENDING` 或 `RUNNING` Job，避免常规情况下重复提交。
- 为每个可提交路径创建 `DingtalkMarkdownExportCreateRequest`，并复用现有异步导出服务。
- 隔离单个路径的提交异常；一个路径失败后，仍继续处理本轮其他路径。
- 记录每个路径的提交、跳过、失败和本轮汇总日志。

### 3.2 不负责什么

- 不实现 Wiki 内容下载、转换和缓存发布，这些属于钉钉文档导出模块。
- 不提供定时计划的数据库 CRUD、HTTP 管理接口或前端页面；首版通过部署配置管理，修改后需要重启应用。
- 不生成 ZIP，也不向外部客户端推送文件；交付仍由文档交付模块按请求完成。
- 不提供多实例分布式锁。当前项目是单实例本地存储模型，多实例部署前必须重新设计抢占和幂等边界。
- 不主动重试“提交 Job”失败；下一次 Cron 到点后会重新尝试。导出 Job 内部的文档级重试仍由导出模块负责。
- 不自行修改遗留 Job 状态；启动恢复属于钉钉导出模块，本模块只读取恢复后的 Job 事实。

### 3.3 输入与输出

| 来源/调用方 | 输入 | 前置条件 | 输出 | 接收方 |
| --- | --- | --- | --- | --- |
| `application.yml` 或环境变量 | 开关、Cron、时区、Wiki 路径、递归开关、输出目录 | Cron 和时区合法，路径能被当前钉钉操作人访问 | `DingtalkScheduledSyncProperties` | Scheduler、Service |
| Spring 调度器 | 到点触发信号 | 应用正在运行且功能已启用 | 一次同步提交轮次 | `DingtalkScheduledSyncService` |
| `DingtalkScheduledSyncService` | 规范化后的 Wiki 路径 | MySQL 可查询，导出服务可用 | 0 到多个异步导出 Job、汇总日志 | 钉钉导出模块、运维日志 |
| `dingtalk_export_job` | 同路径 Job 状态和更新时间 | Flyway V1 已执行 | 是否存在近期活跃任务 | 定时同步去重逻辑 |

## 4. 使用的技术以及具体用法

| 技术、库或模式 | 解决的问题 | 为什么选择 | 在本模块中的实际位置和调用方式 | 关键配置 |
| --- | --- | --- | --- | --- |
| Spring `@Scheduled` | 在固定时间自动执行 Java 方法 | 项目已经启用 Spring 调度，单实例 MVP 无需新增组件 | `DingtalkScheduledSyncScheduler.trigger` | `cron`、`zone` |
| `@ConditionalOnProperty` | 默认不创建真实定时任务 | 防止未配置租户时意外调用钉钉 | `enabled=true` 时才注册 Scheduler | `enabled` |
| `@ConfigurationProperties` | 把环境变量绑定成类型明确的配置对象 | 与现有导出配置模式一致 | `DingtalkScheduledSyncProperties` | `dingtalk.scheduled-sync.*` |
| MyBatis 查询 | 判断同路径是否有近期活跃 Job | 复用已有任务事实，不新增定时状态表 | `countRecentActiveByWikiPath` 查询 Job 表 | `job-timeout-seconds` |
| 逐项失败隔离 | 防止一个错误路径阻断整批路径 | 多路径同步需要部分成功语义 | Service 在每个路径外层捕获运行时异常 | 日志中的 `failed` |

Cron 是六段 Spring 表达式，顺序为“秒 分 时 日 月 星期”。例如 `0 0 2,14 * * *` 表示每天 02:00 和 14:00 各触发一次。

## 5. 代码地图

| 代码位置 | 类型/符号 | 职责 | 谁调用它 | 它调用谁 |
| --- | --- | --- | --- | --- |
| `config/DingtalkScheduledSyncProperties.java` | 配置属性类 | 保存开关、Cron、时区、路径和导出选项 | Spring Boot 配置绑定、同步 Service | 无 |
| `scheduledsync/DingtalkScheduledSyncScheduler.java` | `trigger` | 按 Cron 到点发起一轮同步 | Spring 调度线程 | `DingtalkScheduledSyncService` |
| `scheduledsync/DingtalkScheduledSyncService.java` | `synchronizeConfiguredPaths` | 规范化路径、去重、隔离失败并创建 Job | Scheduler | Job Mapper、`DingtalkMarkdownExportService` |
| `scheduledsync/domain/DingtalkScheduledSyncRunResult.java` | 结果记录 | 保存本轮提交、活跃跳过和失败数量 | 同步 Service、测试 | 无 |
| `dingtalk/mapper/DingtalkExportJobMapper.java` | `countRecentActiveByWikiPath` | 声明近期活跃 Job 查询 | 同步 Service | MyBatis XML |
| `resources/mapper/DingtalkExportJobMapper.xml` | 同名 SQL | 按路径、状态和更新时间计数 | MyBatis | MySQL `dingtalk_export_job` |
| `resources/application.yml` | `dingtalk.scheduled-sync` | 声明默认值和环境变量入口 | Spring Boot | 配置属性类和 `@Scheduled` |
| `dingtalk/recovery/DingtalkExportRecoveryRunner.java` | 启动恢复上游契约 | 在启动阶段终结上一 JVM 遗留活动状态 | Spring Boot | 导出恢复 Service、Job Mapper |

## 6. 子模块详解

### 6.1 定时触发与配置开关

#### 解决什么问题

系统需要在无人操作时按业务时段启动同步，同时在开发、测试或配置未完成时保持关闭。

#### 代码如何实现

`DataPlatformApplication` 已有 `@EnableScheduling`。只有 `DINGTALK_SCHEDULED_SYNC_ENABLED=true` 时，`@ConditionalOnProperty` 才创建 `DingtalkScheduledSyncScheduler`。Spring 根据 `cron` 和 `zone` 计算下一次触发时间，到点调用 `trigger`，该方法只把工作转交给 Service。

#### 正常链路示例

配置 `cron=0 0 2,14 * * *`、`zone=Asia/Shanghai` 后，应用每天北京时间 02:00 和 14:00 调用一次 `trigger`。默认 `enabled=false` 时 Scheduler Bean 不存在，不会创建任何导出 Job。

#### 异常与边界

- 非法 Cron 或时区会在 Spring 注册定时任务时导致应用启动失败，应先修正配置。
- 修改环境变量不会热更新已经注册的任务，需要重启应用。
- 应用在某个触发点停机时不会补跑错过的轮次。

#### 如何验证

`DingtalkScheduledSyncPropertiesTests` 验证多时段 Cron、时区、多路径和默认关闭值的绑定。真实环境可临时改为每分钟一次的 Cron，确认日志出现触发汇总后恢复正式配置。

### 6.2 路径去重、活跃检查与任务提交

#### 解决什么问题

同一配置可能重复列出路径，上一次大任务也可能尚未完成。直接重复创建会浪费钉钉配额、线程和磁盘，因此提交前必须检查。

#### 代码如何实现

1. `normalizedWikiPaths` 统一路径分隔符、修剪各段、精确去重并按层级排序；祖先路径已经覆盖后代时跳过后代，比较使用完整路径段边界。
2. Service 用当前时间减去 `DINGTALK_JOB_TIMEOUT_SECONDS` 得到活跃时间窗口下界。
3. `countRecentActiveByWikiPath` 只统计同路径、状态为 `PENDING/RUNNING` 且 `updated_at` 未早于下界的 Job。
4. 有活跃 Job 时记录跳过日志；没有时创建请求，写入递归开关和输出目录，并调用 `DingtalkMarkdownExportService.create`。
5. 同步属性未单独设置输出目录时，回退到 `DingtalkExportProperties.deliveryOutputDirectory`。

#### 正常链路示例

本轮路径为 `知识库A/产品` 和 `知识库B/研发`。前者有 10 分钟前更新的 `RUNNING` Job，后者没有；在默认 7200 秒窗口下，前者计入 `skippedActive=1`，后者创建 `exp_...` Job 并计入 `submitted=1`。创建接口立即返回，真正下载仍在导出线程池异步进行。

#### 异常与边界

- 单路径查询数据库、解析路径或创建 Job 失败时计入 `failed`，继续下一个路径。
- 应用正常完成启动恢复后，上一 JVM 遗留的活动 Job 已变为 `FAILED/DINGTALK_EXPORT_INTERRUPTED`，不会进入本查询；无需等待 Job 超时窗口。
- 若恢复事务失败，应用启动失败，不会在遗留状态未完整对账时继续定时提交。
- 查询和插入不是跨实例原子操作；两个实例同时到点仍可能重复创建 Job。
- 一轮仅负责提交，不等待所有导出完成，因此结果统计不是文档同步成功数。

#### 如何验证

`DingtalkScheduledSyncServiceTests` 覆盖空配置、空白与重复路径、活跃跳过、输出目录回退和单路径失败隔离；`DingtalkExportMapperTests` 覆盖路径、状态、超时窗口以及启动恢复边界查询。启动恢复内部状态变化由导出模块的 `DingtalkExportRecoveryServiceTests` 验证。

## 7. 核心调用链与数据流

```mermaid
sequenceDiagram
    participant Clock as Spring 调度器
    participant Scheduler as ScheduledSyncScheduler
    participant Sync as ScheduledSyncService
    participant DB as MySQL
    participant Export as DingtalkMarkdownExportService
    Clock->>Scheduler: Cron 到点
    Scheduler->>Sync: synchronizeConfiguredPaths()
    loop 每个去重后的 Wiki 路径
        Sync->>DB: 查询近期 PENDING/RUNNING Job
        alt 已有活跃 Job
            Sync->>Sync: 记录 skippedActive
        else 没有活跃 Job
            Sync->>Export: create(wikiPath, recursive, outputDirectory)
            Export->>DB: INSERT Job(PENDING)
            Export-->>Sync: jobId
        end
    end
    Sync-->>Scheduler: submitted/skippedActive/failed
```

本模块的成功终点是“导出 Job 已提交”，不是“远端文档已经下载”。提交后的 Job 状态、文档状态和缓存文件由导出模块推进；排查时先从本轮汇总找到是否提交，再按 `jobId` 查询导出状态。

## 8. 数据、接口与配置

### 8.1 数据结构

本模块不新增表。它只读 `dingtalk_export_job.wiki_path/status/updated_at` 判断近期活跃任务，并通过导出服务向同一表插入普通 Job。这样手动和定时任务保持相同数据契约，但当前数据库无法区分 Job 的触发来源。

### 8.2 接口契约

首版不提供 HTTP 接口。模块向下游调用现有 Java 接口 `DingtalkMarkdownExportService.create(DingtalkMarkdownExportCreateRequest)`；返回的 `jobId` 只写日志，仍可使用现有 `GET /api/dingtalk/markdown-exports/{jobId}` 查询。

### 8.3 配置

| 环境变量 | 默认值 | 说明与错误表现 |
| --- | --- | --- |
| `DINGTALK_SCHEDULED_SYNC_ENABLED` | `false` | `true` 才注册定时任务，建议完成真实租户手动导出验收后再开启 |
| `DINGTALK_SCHEDULED_SYNC_CRON` | `0 0 2 * * *` | Spring 六段 Cron；支持 `0 0 2,14 * * *` 这样的每日多时段 |
| `DINGTALK_SCHEDULED_SYNC_ZONE` | `Asia/Shanghai` | IANA 时区名；非法值导致启动失败 |
| `DINGTALK_SCHEDULED_SYNC_WIKI_PATHS` | 空 | 逗号分隔多个路径；空时本轮只记录跳过日志 |
| `DINGTALK_SCHEDULED_SYNC_INCLUDE_SUBFOLDERS` | `true` | 是否递归收集每个目标目录的子目录 |
| `DINGTALK_SCHEDULED_SYNC_OUTPUT_DIRECTORY` | 交付输出目录 | 必须是绝对本地路径；为空时回退到 `delivery-output-directory` |

PowerShell 示例：

```powershell
$env:DINGTALK_SCHEDULED_SYNC_ENABLED="true"
$env:DINGTALK_SCHEDULED_SYNC_CRON="0 0 2,14 * * *"
$env:DINGTALK_SCHEDULED_SYNC_ZONE="Asia/Shanghai"
$env:DINGTALK_SCHEDULED_SYNC_WIKI_PATHS="知识库A/产品,知识库B/研发"
mvn spring-boot:run
```

## 9. 并发、容量与健壮性

- 一次 Cron 触发按配置顺序同步提交路径，不会为每个路径额外创建调度线程；导出任务进入既有 `dingtalkJobExecutor`。
- 同一轮配置路径会去重，同一路径的近期活跃 Job 会跳过。此机制减少重复任务，但不是数据库唯一约束。
- 单实例重启时，导出恢复会先把旧活动状态置为失败，去重逻辑只阻止本次进程中真正仍活动的近期任务。
- 每个路径失败独立，汇总日志包含 `submitted`、`skippedActive`、`failed`；当前没有指标、告警和独立运行历史表。
- 路径数量过多时，数据库查询和任务入队会线性增长；线程池队列上限仍为 1000。扩大到大量路径前需要测入队拒绝、钉钉限流和磁盘容量。
- 当前不支持多实例。若启动两个实例，两者会在同一时刻查询并可能同时插入，必须在扩容前引入数据库抢占、分布式锁或具备幂等语义的持久化调度器。

## 10. Task 实现记录

### Task 2026-08-06：配置驱动的定时同步 MVP

- 背景与目标：手动下载链路已经完成，需要每天在指定时段自动同步一个或多个 Wiki 路径，并避免常规重复运行。
- 增强前：只有 HTTP 或文档交付请求能创建导出 Job，系统不会主动同步。
- 增强后：部署者可用开关、Cron、时区和路径列表启用自动同步；每轮复用已有增量导出，跳过近期活跃路径并隔离单路径提交失败。
- 方案与取舍：采用 Spring 单实例配置调度，未引入 Quartz、数据库计划表或管理 API。它满足当前可逆 MVP，代价是修改计划需重启、错过时段不补跑且不能保证多实例互斥。
- 实现步骤：新增配置绑定和条件 Scheduler；新增同步编排 Service；为 Job Mapper 增加近期活跃查询；补配置、Service 和 Mapper 测试；更新三份项目文档。
- 代码改动：核心新增 `DingtalkScheduledSyncProperties`、`DingtalkScheduledSyncScheduler`、`DingtalkScheduledSyncService`、`DingtalkScheduledSyncRunResult`；修改 `DingtalkExportJobMapper`、XML 和 `application.yml`。
- 链路与数据变化：Cron 到点后按路径查询 Job 表；无近期活跃记录时调用导出 `create` 写入普通 `PENDING` Job；单路径异常只进入本轮失败计数。
- 自动化测试：2026-08-06 使用 Maven 3.9.9 运行 `mvn test`，共 179 个测试，178 通过、0 失败、0 错误、1 个容量 smoke 默认跳过。
- 人工测试：配置测试 Wiki 和每分钟 Cron，启动后观察提交日志，按 `jobId` 查询到终态；保持首个 Job 运行并等待下一触发，预期出现活跃跳过日志；完成后恢复正式 Cron。
- 影响与限制：未调用真实钉钉；没有动态计划管理、补跑、运行历史、告警或多实例互斥。

### Task 2026-08-07：接入导出启动恢复后的活动状态语义

- 背景与目标：上一 JVM 遗留的 `PENDING/RUNNING` Job 会被本模块当成近期活动任务，导致定时触发日志持续显示跳过；需要让去重继续保留，同时由下游导出模块恢复真实状态。
- 增强前：重启遗留记录在近期窗口内阻塞同路径提交，超过窗口后虽可新建，旧记录仍是假活动状态。
- 增强后：应用启动时导出模块先把遗留 Job 终结为 `FAILED/DINGTALK_EXPORT_INTERRUPTED`；本模块无需修改查询或删除去重，下一次 Cron 可正常创建新 Job。
- 方案与取舍：状态修复归属产生并拥有 Job 状态机的导出模块，定时模块只消费状态；这样手动导出、交付导出和定时导出共用同一恢复规则，避免在 Scheduler 中加入来源不完整的修复 SQL。
- 调用链变化：启动恢复完成 -> Cron 到点 -> `countRecentActiveByWikiPath` 只统计真正近期且仍活动的 Job -> 跳过或创建。定时配置、结果计数和日志契约均不变。
- 自动化验证：`DingtalkScheduledSyncServiceTests` 与恢复、Mapper 测试组成 11 个针对性测试并全部通过；2026-08-07 全量 `mvn test` 共 182 个测试，181 通过、0 失败、0 错误、1 个容量 smoke 默认跳过。
- 人工测试：先留下一个同路径 `RUNNING` Job 并重启单实例服务，确认旧 Job 变为中断失败；等待下一个 Cron，预期 `submitted=1` 而不是 `skippedActive=1`。随后在新 Job 真实运行期间再次触发，仍应看到活动跳过。
- 影响与限制：没有删除定时去重、没有新增触发来源；多实例共享数据库时恢复可能误伤其他实例的活动 Job，因此当前仍只支持单实例。

## 11. 排障手册

| 现象 | 最可能原因 | 查看位置 | 定位步骤 | 处理或恢复方法 |
| --- | --- | --- | --- | --- |
| 到点没有任何日志 | 开关为 false、Cron/时区理解错误或应用未运行 | 启动配置、进程状态 | 核对 Scheduler Bean 和下一触发时间 | 修正配置并重启 |
| 日志提示没有 Wiki 路径 | 环境变量为空或列表绑定错误 | `DINGTALK_SCHEDULED_SYNC_WIKI_PATHS` | 启动时核对实际配置来源，不打印密钥 | 设置逗号分隔路径并重启 |
| 路径一直被跳过 | 本次进程确有近期活动 Job，或启动恢复未成功 | Job 表、启动日志、`job-timeout-seconds` | 查询同路径状态、`updated_at`、进程启动时间和恢复日志 | 当前任务等待完成；旧进程遗留时修复恢复异常并重启，不要删除去重 |
| 已提交但文档未更新 | 问题发生在下游导出 Job | 提交日志中的 `jobId`、导出查询接口 | 查看 Job `status/error_code/message` 和文档表 | 按导出模块排障，不要重复缩短 Cron |
| 应用启动失败 | Cron 或时区非法 | Spring 启动异常 | 核对六段 Cron 和 IANA 时区 | 修正后重启 |
| 多实例出现重复 Job | 查询与插入不是分布式原子操作 | 多实例同一时刻日志和 Job 表 | 比较路径、创建时间和实例日志 | 暂时只启用一个实例的定时开关 |

## 12. 如何继续扩展

- 动态管理计划：新增计划表、运行表和鉴权管理 API，把 Cron、时区、路径和开关作为持久化数据；迁移时保留配置模式作为紧急关闭开关。
- 多实例部署：在“读取到期计划并抢占”处建立数据库条件更新或选用持久化调度器，确保同一计划同一触发点只有一个所有者，并补并发集成测试。
- 失败补跑与告警：区分提交失败和导出失败，保存每轮计划运行记录，再基于明确重试上限和告警渠道实现；不能只依赖日志文本反推状态。
- 观察页面：读取计划运行记录和现有导出 Job，而不是创建另一套文档进度状态。

当前已知限制是配置变更需重启、停机错过不补跑、Job 无定时来源字段、无指标告警以及不支持多实例互斥。启动恢复只解决单实例重启遗留状态，不提供错过时段补跑。出现运营人员需要在线改计划、合规要求审计每轮、或系统准备多实例部署时，应进入下一阶段架构设计。

## 13. Task 2026-08-10：重叠路径保护与可读快照协作

- 配置路径先统一正反斜杠、压缩重复分隔符、修剪路径段并精确去重，再按层级从浅到深处理。
- 同一轮同时配置祖先与后代路径时只提交祖先，例如 `软件部_AI应用` 会覆盖 `软件部_AI应用/01_技术规范类`；判断使用完整路径段边界，`Segment/1` 不会误覆盖 `Segment/10`。
- 不相交的子目录仍分别提交。下游可读发布器按工作区锁串行替换各自范围，因此手动 Job 与定时 Job 即使范围相交也不会同时修改同一可读目录树。
- 每个完成的导出 Job 会在相同输出根目录生成或更新 `exported/<知识库>/<目录...>`。配置多个知识库时在 `exported` 下分别创建知识库目录；配置同一知识库的多个不相交子目录时分别更新对应子树。
- 此保护只折叠同一轮配置内明显冗余的路径，不是多实例分布式互斥，也不改变数据库中的近期活动 Job 去重规则。

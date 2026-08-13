# 项目事实文档

> 只供 Codex 在新会话、上下文压缩或任务切换后恢复准确状态。保持精炼；实现细节与历史原因放到对应模块开发者文档。

## 产品目标

- 目标用户：通过后端接口获取钉钉知识库离线文档包或后续文本问答结果的内部系统，以及维护该链路的后端开发者。
- 解决的问题：统一处理钉钉 Wiki 定时同步、路径定位、异步导出、内容本地化、增量缓存、安全下载、客户端隔离和 ZIP 交付；当前开始建设 exported 快照到文本 RAG 的可调试链路。
- 最终效果：系统能按指定时段自动同步 Wiki；已授权调用方能获取离线 ZIP；后续文本 RAG 能基于多个知识库给出有来源的答案。当前完成 RAG 快照读取、保守规范化、精确去重、Markdown 结构解析、可替换 Embedding 客户端和 `bge-m3` 本地精确 token 计数，尚未生成最终检索块，也不能索引、检索或回答。
- 当前 MVP：既有导出/交付来源仅支持 `DINGTALK_WIKI` 与 `REFRESH_IF_STALE`；RAG 当前实现纯 Java 全量读取、内存精确去重、Markdown AST 结构解析、默认关闭的本地 Ollama + `bge-m3` 模型适配，以及默认关闭的官方 tokenizer 本地计数器。
- 明确非目标：RAG 首版暂不做权限/ACL、OCR、图片理解、多模态检索、GraphRAG、Agentic RAG 和前端；既有导出暂不做多文档来源、对象存储、分布式队列、任务取消/续跑、`USE_CACHE` 和 `FORCE_REFRESH`。
- 完成标准：客户端能创建、查询和下载自己的任务；越权、幂等冲突、过期、超限、危险路径和不安全下载均有确定行为；自动测试通过。

## 约束与规模

- 环境：JDK 21、Maven 3.8.6/3.9.x、Spring Boot 3.5.16、MySQL 8.x，默认端口 `8080`；无 Maven Wrapper。
- 存储与执行：任务状态在 MySQL，缓存和 ZIP 在本地文件系统，异步任务在当前 JVM 的有界线程池执行。
- 默认容量：每个交付最多 1000 篇文档，ZIP 最多 1 GiB，单附件最多 100 MiB。
- 默认并发：导出 Job 2，单文档导出 3，交付编排 2；每个线程池队列 1000。
- 默认超时：连接 10 秒、读取 120 秒、远端导出轮询 300 秒、单文档 600 秒、Job 7200 秒；临时错误最多重试 2 次。
- 安全：秘密不得进入 Git 或日志；交付 API 必须鉴权和校验路径授权；远程下载只允许 HTTPS、允许列表主机和公网 DNS；文件与 ZIP 路径不得逃逸受管目录。

## 架构事实

- 技术栈：Spring MVC、Jakarta Validation、MyBatis、Flyway、MySQL、Apache HttpClient 5、Springdoc/Knife4j、Lombok、flexmark、DJL Hugging Face tokenizers、JUnit 5、H2。
- 大模块：`scheduledsync` 负责按时创建同步 Job；`dingtalk` 负责把远端 Wiki 变成本地缓存和 exported 快照；`documentdelivery` 负责把缓存安全交付给外部客户端；`rag` 逐步把 exported 转为可检索、可回答的文本知识。
- 依赖方向：`scheduledsync` 和 `documentdelivery` 都调用 `dingtalk`；`rag` 只读取 `dingtalk` 产出的 exported 文件契约，不反向调用导出服务。RAG 内部规划为 ingestion -> processing（规范化/去重、结构解析与精确 token 计数已实现；最终尺寸控制未实现）-> embedding client（统一接口与 Ollama 适配已实现）-> index -> retrieval -> rerank -> answer -> evaluation。
- 关键决策：客户端级数据隔离；幂等唯一键 `(client_id,idempotency_key)`；文档缓存通过 staging 原子发布；ZIP 只读取受信导出记录并限制路径和大小；单实例启动时统一终结上一 JVM 遗留的活动导出 Job 和文档。
- 扩展边界：`DingtalkClient`、`DocumentPathResolveService`、`DocumentPackageService` 分别隔离外部 API、来源解析和打包实现。

## 模块与文档地图

| 大模块 | 职责 | 当前状态 | 依赖 | 开发者文档 | 下一步 |
| --- | --- | --- | --- | --- | --- |
| 钉钉文档导出 | 路径发现、收集、导出、转换、增量缓存、安全下载、进度和启动恢复 | 已实现；自动测试覆盖，真实租户待验收 | 钉钉 OpenAPI、MyBatis、本地文件 | `docs/modules/01-dingtalk-export.md` | 真实租户联调与生产容量基线 |
| 文档交付 | 客户端鉴权、路径授权、幂等、导出编排、ZIP、下载、清理和恢复 | 已实现；自动测试覆盖，真实客户端待验收 | 钉钉导出模块、MyBatis、本地文件 | `docs/modules/02-document-delivery.md` | 真实客户端端到端验收 |
| 定时同步 | Cron/时区触发、多 Wiki 路径提交、近期活跃 Job 去重和失败隔离 | 配置驱动 MVP 已实现；真实时钟和租户待验收 | Spring 调度、钉钉导出模块、Job Mapper | `docs/modules/03-scheduled-sync.md` | 真实环境定时触发验收 |
| 文本 RAG | 读取 exported，后续负责处理、索引、混合召回、精排、回答和评测 | Task 1–4 已验收；Task 5 已实现待验收；其余未实现 | 本地 exported、flexmark、DJL tokenizer、Ollama `bge-m3`；后续 Lucene | `docs/modules/04-rag.md` | 验收 Task 5，未验收前不进入下一 Task |

共享 `common`、`component` 和 `config` 不是独立业务大模块；其实现按主要使用方记录在上述三份文档中。

## 当前工作

- 当前里程碑：文本 RAG 分模块开发，已经建立 ingestion、规范文档、Markdown 结构地图、可替换 Embedding 调用边界和与模型一致的本地 token 计数边界。
- 当前 Task：2026-08-13 RAG Task 5 已实现并完成自动验证，等待用户验收；没有开始最终 chunk、overlap、Lucene 或检索。
- 所属大模块：文本 RAG，统一 token 接口与具体计数器位于 `rag.component`，计数结果位于 `rag.domain`，条件装配位于 `config`，错误码复用 `common.exception`。
- 验收标准：使用官方 `bge-m3/tokenizer.json` 本地精确计数并包含模型特殊 token；不调用 Embedding；超过 512 token 不被 DJL 默认值截断；资源缺失、摘要不符和运行失败有明确边界；普通启动不依赖 tokenizer 文件。
- 允许范围：tokenization properties/configuration、RAG component/domain、公共错误码、DJL tokenizer 依赖、Git 忽略规则、单元/并发/资源异常/本地真实模型 smoke、RAG 模块文档与项目事实；未修改用户现有 `application.yml`、数据库、Controller 或既有业务链路。
- 明确不做：最终 chunk、最大块长度、overlap、超长结构拆分、Lucene、向量持久化、检索、精排、回答、评测、线上 tokenizer adapter、权限、OCR/图片和多模态。
- 当前已完成：`RagTokenCounter`、`BgeM3TokenCounter`、`RagTokenCount`、默认关闭的 `RagTokenizationProperties` 与条件配置、官方 tokenizer SHA-256 校验、无截断本地计数和资源释放。
- 当前验证结果：Task 5 默认定向测试 14 个，11 通过、3 个真实 smoke 跳过；显式本地 tokenizer + Ollama 校准 3/3 通过；完整 `mvn test` 共 249 个测试，240 通过、0 失败、0 错误、9 个条件 smoke 跳过。
- 必须保持：本地 tokenizer 加载时 `truncation=false`；计数包含 `<s>` 与 `</s>`；`.rag-models/` 不进入 Git；运行时不下载模型；切换 tokenizer 或模型时必须同步摘要、上下文配置并重新校准。
- 下一步：先由用户验收 Task 5；未验收前不规划或实现下一 Task，不实现切块、索引、检索或线上模型适配器。
- 前置条件：后续尺寸控制应消费 `RagSegmentationResult.documents()` 并调用 `RagTokenCounter`；不能把 Ollama 批量 `prompt_eval_count` 当成逐条 tokenizer 结果。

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
| 2026-08-11 RAG Task 1：快照读取 | 文本 RAG | 多知识库 exported 全量读取为统一 Java 对象，保留引用与源覆盖失败并隔离局部坏文档 | 全量 194 通过、2 跳过；真实快照 459/20/0 | `docs/modules/04-rag.md` |
| 2026-08-12 RAG Task 2：规范化与精确去重 | 文本 RAG | 保守统一 BOM/换行并全局合并完全相同正文，保留全部不同来源和稳定主来源 | 单元 13/13；真实联合 21/21、459/378/81/459 | `docs/modules/04-rag.md` |
| 2026-08-12 RAG Task 3：Markdown 结构解析 | 文本 RAG | 将规范文档无损解析为标题路径、章节、结构块和原文字符区间 | 规则 10/10；真实 378/3398/21899，正文零丢失 | `docs/modules/04-rag.md` |
| 2026-08-12 RAG Task 4：通用 Embedding 模型适配 | 文本 RAG | 建立可替换模型接口并实现默认关闭的本地 Ollama + `bge-m3` 适配，严格校验请求与向量契约 | 定向 14 个、2 跳过；真实模型 2/2；完整 235 个、6 跳过 | `docs/modules/04-rag.md` |
| 2026-08-13 RAG Task 5：官方 tokenizer 本地精确计数 | 文本 RAG | 使用经 SHA-256 固定的官方 `bge-m3` tokenizer 在本地逐条精确计数，不执行向量推理且不静默截断 | 定向 14 个、3 跳过；真实校准 3/3；完整 249 个、9 跳过 | `docs/modules/04-rag.md` |

## 用户决定

| 决定 | 结论 | 原因与约束 |
| --- | --- | --- |
| 文档结构 | AI 文档一份；开发者文档按两个业务大模块拆分 | 避免聚合手册混杂模块内部细节 |
| 文档语言 | 中文；代码、配置、状态和表名保留英文 | 便于新人理解并能直接搜索源码 |
| 当前来源与策略 | `DINGTALK_WIKI` + `REFRESH_IF_STALE` | 其他枚举值尚未实现 |
| 当前存储 | MySQL 状态 + 本地文件 | 与现有缓存、打包和清理实现一致 |
| 定时同步首版 | Spring 配置驱动，默认关闭 | 符合当前单实例模型，避免提前引入计划表和分布式调度 |
| 导出重启恢复 | 启动时终结旧活动状态，不续跑 | 进程内线程池无法恢复原 Future；明确失败比长期假活跃更可靠 |
| RAG 首版架构 | 单实例使用嵌入式 Apache Lucene，规划 BM25 + HNSW + RRF + reranker | 当前规模为每库约 300–1000 篇短文档，OpenSearch 运维成本没有收益；Lucene 尚未在 Task 1 引入 |
| RAG ingestion 去重 | 保留所有文档和引用出现位置，不在读取阶段去重 | 避免丢失知识库、路径和父引用语义；规范化与去重由 processing 决定 |
| RAG 暂缓能力 | 首版不做权限/ACL、OCR、图片理解和多模态 | 用户明确要求分阶段聚焦文本效果；这些能力不能被误认为已经支持 |
| RAG Task 1 代码结构 | 单一 `RagSnapshotReader` + `rag.domain`，不创建 `Service/Impl` | 当前没有 Controller 且只有一个文件系统实现；异常机制复用 common，RAG 专属扫描结果不进入 common |
| RAG Task 2 去重边界 | 只删除一个开头 BOM、统一换行，并以规范化 SHA-256 + 全文相等合并 | 保留 Markdown 结构，避免清洗和相似度规则干扰后续效果调试；哈希碰撞也不会误合并 |
| RAG Task 2 主来源 | 顶层优先，其次引用深度，再按知识库、路径、UUID 和稳定补充字段排序 | 同一正文可跨知识库和路径出现，需要确定性展示来源，同时保留全部来源 |
| RAG Task 3 与最终切块分离 | 先用 flexmark 建结构地图，后续再按确定的 Embedding tokenizer 控制尺寸 | Task 3 当时模型未定；避免固定字符切断表格/代码，也避免换模型时重写 Markdown 解析 |
| RAG Task 3 无损边界 | 原文字符区间切片，空白/未知间隙也成为块 | flexmark 用于识别语法而不是重新渲染，确保所有 Markdown 字符可追溯 |
| RAG Embedding 边界 | 调用方依赖 `RagEmbeddingClient`，当前由 Ollama + `bge-m3` 实现 | 以后线上模型通过独立 adapter 接入，不改切块、索引和检索调用方 |
| RAG 模型与截断 | 当前 `bge-m3` 为 1024 维、8192 token，强制 `truncate=false` | 防止超长正文被静默截断；最终尺寸由后续切块负责 |
| RAG 模型切换 | 模型名称、算法、provider 或维数变化后重建全部向量索引 | 不同模型的向量空间不可直接混合比较 |
| RAG token 计数来源 | 使用官方 `BAAI/bge-m3` 的 `tokenizer.json` 和 DJL 本地原生 tokenizer；不调用 Ollama 做日常计数 | Ollama 每次计数会执行完整向量推理，批量响应也只有合计值；本地 tokenizer 更快且可逐条复用 |
| RAG tokenizer 完整性 | 文件不提交 Git，部署时放入 `.rag-models/bge-m3/tokenizer.json` 并校验固定 SHA-256 | 避免把 17 MiB 模型资源放进源码，也防止文件被错误替换后悄悄改变 chunk 边界 |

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
| RAG 当前到 token 计数边界 | 已能调用本地模型并精确计算任意一条文本的 token 数，但尚未生成最终 chunk，也没有索引、检索或回答 | Task 5 边界 | 用户验收后逐个审批后续小 Task |
| RAG 本地 Embedding 依赖 | 启用后依赖 Ollama 进程和本机模型；当前 CPU 推理不构成生产 SLA | 默认关闭；真实 `bge-m3` 已冒烟 | 部署时检查进程、模型版本和资源，线上 adapter 另立 Task |
| RAG 本地 tokenizer 资源 | 启用 token 计数时必须存在匹配摘要的 17,098,108 字节官方文件；文件不会随 Git 分发 | 默认关闭；本机文件与远端摘要已核对 | 部署流程显式下载并校验，不能关闭摘要检查 |
| RAG 全量扫描 | 每次重新读取所有 Markdown，尚无增量状态 | 当前每库 300–1000 篇可接受，未做生产性能基线 | 索引版本与提交一致性明确后再设计增量 |
| RAG 全量内存去重 | 同一次处理会持有输入正文、规范化正文和分组；超大语料会提高峰值内存 | 当前每库 300–1000 篇短文档，真实 459 篇已验证 | 规模明显增长后基于生产基线设计分批或增量处理 |
| RAG 全量 AST 解析 | 规范正文、AST、章节和块原文同时占用内存；复杂大文档节点较多 | 真实 378 篇、最长约 39K 字符已验证，未测 1000 篇峰值内存 | 最终索引链路确定后做容量基线，必要时逐文档处理并及时释放 AST |
| 文本 RAG 忽略图片语义 | Markdown 图片链接可留在正文，但图片内容不可检索 | 用户确认暂缓 OCR/图片模块 | 后续单独设计多模态 ingestion，不混入文本 Task |

## 验证状态

- Task 2 定向验证：2026-08-12 使用 Java 21 和 Maven 3.9.9 运行规范化单元测试 13/13 通过；启用真实 exported 后联合测试 21/21 通过，读取结果 459/20/0，规范化结果 459 个输入、378 个规范文档、81 个重复出现、459 个来源。
- 最近完整回归：2026-08-12 使用 Java 21 和 Maven 3.9.9 运行 `mvn test`，共 210 个测试，207 通过、0 失败、0 错误、3 个条件 smoke 跳过；其中两个真实 RAG smoke 因未传路径而按设计跳过，已由上面的定向命令单独启用验证。
- Task 3 定向验证：2026-08-12 使用 Java 21 和 Maven 3.8.6 运行规则测试 10/10 通过；启用真实 exported 后 Task 1→2→3 联合测试 32/32 通过，结构结果为 378 篇文档、3,398 个章节、21,899 个块且正文零丢失。
- 最近完整回归：2026-08-12 使用 Java 21 和 Maven 3.8.6 运行 `mvn test`，共 221 个测试，217 通过、0 失败、0 错误、4 个条件 smoke 跳过；三个真实 RAG smoke 未传路径时按设计跳过，已由上面的真实联合测试单独启用验证。
- Task 4 定向验证：2026-08-12 使用 Java 21 和 Maven 3.8.6 运行配置、Ollama 客户端、Embedding domain 与真实 smoke 测试，共 14 个测试，12 通过、0 失败、0 错误、2 个真实模型 smoke 默认跳过。
- Task 4 真实模型验证：显式启用本机 Ollama `bge-m3` 后 2/2 通过；模型 1024 维，预热后单条约 129 ms/11 tokens，批量 8 条约 370 ms/合计 124 tokens，相关与不相关相似度分别为 0.7409/0.4950，超长输入按 `truncate=false` 明确失败。
- 最近完整回归：2026-08-12 使用 Java 21 和 Maven 3.8.6 运行 `mvn test`，共 235 个测试，229 通过、0 失败、0 错误、6 个条件 smoke 跳过；其中两个 Embedding smoke 需要本地模型，已由上面的显式命令单独验证。
- Task 5 定向验证：2026-08-13 使用 Java 21、Maven 3.8.6 和 Maven Central 运行配置、计数器、domain 与默认 smoke，共 14 个测试，11 通过、0 失败、0 错误、3 个真实 smoke 默认跳过。
- Task 5 真实模型校准：官方 tokenizer SHA-256 为 `21106b6d7dab2952c1d496fb21d5dc9db75c28ed361a05f5020bbba27810dd08`；中文、英文、中英混合、Markdown 表格、代码围栏的本地计数逐条等于 Ollama；约 700 词样本计数大于 512 且仍与 Ollama 一致，超过 8192 的样本返回完整计数并标记超限，3/3 smoke 通过。
- 最近完整回归：2026-08-13 使用 Java 21、Maven 3.8.6 和 Maven Central 运行 `mvn test`，共 249 个测试，240 通过、0 失败、0 错误、9 个条件 smoke 跳过；三个 tokenizer smoke 已由上面的显式命令单独验证。
- 容量命令：`mvn -Dsmoke.enabled=true -Dsmoke.doc-count=1000 -Dtest=DingtalkExportCapacitySmokeTests test`。
- 尚未验证：真实钉钉端到端、生产 MySQL 与磁盘、多实例并发、真实网络故障、生产性能基线。
- 人工验收：仓库中没有可证明已经完成的真实环境验收记录。

## 恢复上下文时必须读取

- 入口：`README.md`、`pom.xml`、`src/main/resources/application.yml`。
- 当前 Task 文档：`docs/modules/04-rag.md`；上游 exported 契约见 `docs/modules/01-dingtalk-export.md`，既有交付与定时模块分别见 `docs/modules/02-document-delivery.md`、`docs/modules/03-scheduled-sync.md`。
- 关键代码：当前 RAG Task 见 `RagSnapshotReader`、`RagDocumentCanonicalizer`、`RagMarkdownSegmenter`、`RagEmbeddingClient`、`OllamaEmbeddingClient`、`RagTokenCounter`、`BgeM3TokenCounter` 及各自配置和结果对象；既有链路见 `ReadableDocumentSnapshotPublisher`、`DingtalkMarkdownExportServiceImpl`、`DingtalkScheduledSyncService`、`DingtalkExportRecoveryService`、`DingtalkDocumentExportWorker`、`DocumentDeliveryServiceImpl`。
- 数据：`src/main/resources/db/migration/V1__*.sql` 至 `V9__*.sql`、`src/main/resources/mapper/*.xml`。
- 测试：`src/test/java/com/example/dataplatform`。
- 下一步前确认：Task 5 已实现并完成验证但尚待用户验收；验收前不进入下一 Task，不实现最终切块、索引、检索或线上模型/tokenizer adapter；任何新的真实外部调用仍需单独确认。

## 2026-08-10 可读目录镜像事实

- 当前导出同时维护两种本地视图：`cache` 是不可变规范缓存，数据库 `local_path` 和 ZIP 交付继续读取它；`exported` 是按钉钉知识库层级组织、供人工浏览的最新快照。
- `exported/<workspace>` 支持多个知识库；子目录 Job 只替换自己的子树。`SUCCESS` 与增量 `SKIPPED` 文档进入镜像，失败文档省略并写入范围根目录 `_export-report.json`。
- 发布器校验缓存边界、manifest、符号链接和目标路径，使用工作区锁、完整 staging、旧快照备份及失败恢复。它不删除输出根目录下历史遗留的旧可读目录。
- 定时配置中的祖先/后代重叠路径会保留祖先并跳过冗余后代；比较按完整路径段进行，不会把 `A/1` 当成 `A/10` 的祖先。
- 当前限制：空钉钉目录未被持久化，无法出现在 `exported`；真实钉钉、生产 MySQL 和桌面输出仍需人工端到端验收。
- 自动化验证：2026-08-10 使用 Java 21、Maven 3.9.9 执行全量 `mvn test`，共 189 个测试，188 通过、0 失败、0 错误、1 个容量 smoke 默认跳过。
- 关键代码：`ReadableDocumentSnapshotPublisher`、`DingtalkMarkdownExportServiceImpl`、`DingtalkScheduledSyncService`。关键测试：`ReadableDocumentSnapshotPublisherTests`、`DingtalkMarkdownExportServiceImplTests`、`DingtalkScheduledSyncServiceTests`。

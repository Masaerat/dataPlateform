# 项目事实文档

> 只供 Codex 在新会话、上下文压缩或任务切换后恢复准确状态。保持精炼；实现细节与历史原因放到对应模块开发者文档。

## 产品目标

- 目标用户：通过后端接口获取钉钉知识库离线文档包或后续文本问答结果的内部系统，以及维护该链路的后端开发者。
- 解决的问题：统一处理钉钉 Wiki 定时同步、路径定位、异步导出、内容本地化、增量缓存、安全下载、客户端隔离和 ZIP 交付；当前开始建设 exported 快照到文本 RAG 的可调试链路。
- 最终效果：系统能按指定时段自动同步 Wiki；已授权调用方能获取离线 ZIP；后续文本 RAG 能基于多个知识库给出有来源的答案。当前完成 RAG 快照读取到 Lucene 原子发布的单方法全链路编排、知识库过滤的 BM25/向量/RRF 混合召回，以及三路线下质量评测框架，尚不能精排或回答。
- 当前 MVP：既有导出/交付来源仅支持 `DINGTALK_WIKI` 与 `REFRESH_IF_STALE`；RAG 当前实现纯 Java 全量读取、内存精确去重、Markdown AST 结构解析、官方 tokenizer、512/768/96 token 切块规则、统一 Embedding 批处理、不可变 Lucene 版本、严格完整性 pipeline、同一 `CURRENT` 快照上的 SmartCN/BM25、`bge-m3`/Lucene KNN、RRF 混合召回，以及 JSONL 标注集上的 HitRate/Recall/MRR 评测；本地模型仍默认关闭。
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

- 技术栈：Spring MVC、Jakarta Validation、MyBatis、Flyway、MySQL、Apache HttpClient 5、Springdoc/Knife4j、Lombok、flexmark、DJL Hugging Face tokenizers、Apache Lucene 10.5.1、JUnit 5、H2。
- 大模块：`scheduledsync` 负责按时创建同步 Job；`dingtalk` 负责把远端 Wiki 变成本地缓存和 exported 快照；`documentdelivery` 负责把缓存安全交付给外部客户端；`rag` 逐步把 exported 转为可检索、可回答的文本知识。
- 依赖方向：`scheduledsync` 和 `documentdelivery` 都调用 `dingtalk`；`rag` 只读取 `dingtalk` 产出的 exported 文件契约，不反向调用导出服务。RAG 内部由 pipeline 顺序编排 ingestion -> processing -> embedding -> index，再由 retrieval 查询；evaluation 作为离线反馈环验证 retrieval，后续是否进入 rerank 和 answer 必须依据真实问题集结果决定。
- 关键决策：客户端级数据隔离；幂等唯一键 `(client_id,idempotency_key)`；文档缓存通过 staging 原子发布；ZIP 只读取受信导出记录并限制路径和大小；单实例启动时统一终结上一 JVM 遗留的活动导出 Job 和文档。
- 扩展边界：`DingtalkClient`、`DocumentPathResolveService`、`DocumentPackageService` 分别隔离外部 API、来源解析和打包实现。

## 模块与文档地图

| 大模块 | 职责 | 当前状态 | 依赖 | 开发者文档 | 下一步 |
| --- | --- | --- | --- | --- | --- |
| 钉钉文档导出 | 路径发现、收集、导出、转换、增量缓存、安全下载、进度和启动恢复 | 在线文档已实现；物理文件下载代码处于 WIP，真实租户被组织授权等级阻塞 | 钉钉 OpenAPI、MyBatis、本地文件 | `docs/modules/01-dingtalk-export.md` | 补齐下载信息 API 的组织授权后重跑 Task 16 验收 |
| 文档交付 | 客户端鉴权、路径授权、幂等、导出编排、ZIP、下载、清理和恢复 | 已实现；自动测试覆盖，真实客户端待验收 | 钉钉导出模块、MyBatis、本地文件 | `docs/modules/02-document-delivery.md` | 真实客户端端到端验收 |
| 定时同步 | Cron/时区触发、多 Wiki 路径提交、近期活跃 Job 去重和失败隔离 | 配置驱动 MVP 已实现；真实时钟和租户待验收 | Spring 调度、钉钉导出模块、Job Mapper | `docs/modules/03-scheduled-sync.md` | 真实环境定时触发验收 |
| 文本 RAG | 读取 exported，负责处理、索引、混合召回、精排、回答和评测 | Task 1–15 已验收；Task 16 上游快照仍有 1 条真实覆盖失败 | 本地 exported、flexmark、DJL tokenizer、Ollama `bge-m3`、Lucene | `docs/modules/04-rag.md` | 完成 Task 16 后再进行真实全量 Embedding 和索引发布 |

共享 `common`、`component` 和 `config` 不是独立业务大模块；其实现按主要使用方记录在上述三份文档中。

## 当前工作

- 当前里程碑：文本 RAG 已有从 exported 到 Lucene `CURRENT` 的严格全量构建入口，以及同版本 BM25、向量、RRF 混合召回和离线评测；精排和回答尚未实现。
- 当前 Task：Task 16“修复钉钉知识库物理文件下载并重新生成完整 exported 快照”已批准并实现代码，但真实验收被钉钉 `orgAuthLevelNotEnough` 阻塞；当前只能作为 WIP 保存，不能标记完成或进入 Task 17。
- 所属大模块：跨钉钉文档导出与文本 RAG；导出端产生可信 `EXCLUDED/excludedDocuments` 事实，RAG 端只读取并执行严格闸门，不按文件名自行猜测。
- 验收标准：物理 `.xlsx/.xls/.csv/.pdf/.ppt/.pptx/.zip/.rar/.7z` 不再调用只支持在线文档的异步导出接口；完整快照必须有约 19 条可信排除、`failedDocuments=0`，RAG 必须得到 `coverageFailures=0` 和 `issues=0`。
- 允许范围：`DingtalkClient`、`DingtalkHttpClient`、两个纯响应对象、`DingtalkDocumentExportWorker`、相关测试、导出模块文档和项目事实；用户原有 `application.yml` 调试改动保持不动。
- 明确不做：不修改钉钉组织权限、不放松下载安全规则、不手改 `_export-report.json`，不生成正式 Lucene 索引，也不做权限/ACL、OCR、图片理解或多模态检索。
- 当前已实现：新增 UUID 到 `spaceId/dentryId` 的查询、新增 `HEADER_SIGNATURE` 下载信息解析、签名 Header 下载、危险 Header 拒绝、签名跨来源重定向拒绝，以及物理文件和 `.axls` 的分流；物理文件不写 `dingtalkTaskId`。下载仍复用 HTTPS/域名/DNS/大小/超时/逐跳重定向/`.part`/原子移动保护。
- 自动验证结果：Task 16 定向测试 30/30；2026-08-14 使用 Java 21、Maven 3.9.9 执行 `mvn clean test`，共 343 个测试，324 通过、19 个条件 smoke 跳过、0 失败、0 错误。
- 真实验收结果：Job `exp_20260814152935_2cf6d0` 收集 403 篇，最终 `PARTIAL_SUCCESS`，发布 383 篇、排除 19 篇、失败 1 篇。新报告正确得到 `.able=13/.dlink=5/.amind=1`；RAG smoke 为 `documents=470/exclusions=19/coverageFailures=1/issues=0`。
- 当前阻塞：UUID `QOG9lyrgJP3AAkkoHvxxpakEVzN67Mw4`（`SST21-420-V230_0540-2.0 QAC问题清单报告.xlsx`）已成功解析为 `spaceId=26770617708`、`dentryId=225621852692`，但 `POST /v1.0/storage/spaces/{spaceId}/dentries/{dentryId}/downloadInfos/query` 返回 HTTP 403、`orgAuthLevelNotEnough`、`auth level of org is not enough`；可供钉钉支持定位的 requestId 为 `019FFF2D-DC6C-79EE-8FFC-428096270B07`。
- 必须保持：该失败是外部组织授权停止条件，不得改回在线文档导出、扩大下载域名、绕过签名或把 `.xlsx` 伪装成排除项。Task 16 WIP 会推送到远端 `rag-text`，但不代表验收完成。
- 下一步：由钉钉管理员核对当前应用调用“获取文件下载信息”接口所需的应用权限和组织授权等级；授权调整后从 Task 16 真实同步验收继续，只有 `failedDocuments=0` 且 RAG 零覆盖失败后才补全模块文档并完成 Task 16。真实 `bge-m3` 全量构建仍属于后续独立 Task 17。
- 前置条件：真实索引成功发布后，才能准备与该版本来源 UUID 对应的真实评测集；索引、模型或文档变化后必须重新评测。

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
| 2026-08-13 RAG Task 6：基础结构化切块 | 文本 RAG | 按章节和完整 Markdown 块生成带标题上下文、来源区间与受限 overlap 的模型输入；超长结构显式诊断 | 规则 9/9；真实 378 篇生成 3,530 个 chunk，最大 767 token，58 个超长块 | `docs/modules/04-rag.md` |
| 2026-08-13 RAG Task 7：超长结构类型化拆分 | 文本 RAG | 表格按行、代码按空行组/完整行、列表按顶层项拆分，模型上下文与真实原文区间分离 | 规则与 domain 17/17；真实 57/58 个超长结构转为 133 个合法片段，1 个单行表格明确诊断；完整 267/0/0/10 | `docs/modules/04-rag.md` |
| 2026-08-13 RAG Task 8：Embedding 顺序批处理与超长表格补充 | 文本 RAG | 按客户端上限顺序生成向量；补充把最后一个超长表格单元格按安全边界拆开，消除真实语料缺口 | 批处理 9/9；切块 22/22；3,667/459 批；真实 2 条/2 批/1024 维、0 上游失败；用户已验收 | `docs/modules/04-rag.md` |
| 2026-08-13 RAG Task 9：Lucene 全量索引与原子发布 | 文本 RAG | 将完整 chunk/向量/来源写入不可变 Lucene 版本，校验后原子切换 `CURRENT` | 定向 8/8；真实 378/459/3,667/3,667/1024；完整 285 通过、13 跳过；用户已验收 | `docs/modules/04-rag.md` |
| 2026-08-14 RAG Task 10：BM25 文本召回 MVP | 文本 RAG | 从 `CURRENT` 版本按 SmartCN/BM25 检索，并用一个或多个知识库精确过滤 | 定向 6/6；真实 378/3,667/10 hits/98 ms；完整 291 通过、14 跳过；用户已验收 | `docs/modules/04-rag.md` |
| 2026-08-14 RAG Task 11：查询向量与 Lucene KNN 召回 MVP | 文本 RAG | 用与 manifest 一致的模型生成 QUERY 向量，并在指定知识库内执行 cosine HNSW/KNN | 向量 6/6、BM25 6/6；真实 378/3,667/10 hits/168 ms；Ollama 语义第一；完整 297 通过、16 跳过；用户已验收 | `docs/modules/04-rag.md` |
| 2026-08-14 RAG Task 12：BM25 + 向量 RRF 混合召回 MVP | 文本 RAG | 固定一次索引快照执行两路召回，按 chunk ID 和 rank 融合并保留原始诊断 | 混合/BM25/向量 20/20；真实 378/3,667/rank1+rank1；Ollama 语义第一；完整 299 通过、17 跳过；已验收并提交 `3fc2b35` | `docs/modules/04-rag.md` |
| 2026-08-14 RAG Task 13：检索质量评测基线 MVP | 文本 RAG | 读取可版本管理的 JSONL 标注集，一次检索保留 BM25/向量/RRF 三路结果并计算 HitRate、Recall、MRR | 定向 29/29；完整 308 通过、18 跳过；真实标注集待人工准备 | `docs/modules/04-rag.md` |
| 2026-08-14 RAG Task 14：全链路索引构建与真实索引发布 | 文本 RAG | 用一个直接方法编排读取到原子发布，并在任何上游缺口时保持旧 `CURRENT` | pipeline 7/7、联合 66/66；完整 315 通过、19 跳过；真实快照因 20 条覆盖失败正确拒绝；用户已验收 | `docs/modules/04-rag.md` |
| 2026-08-14 RAG Task 15：区分主动排除与真实导出失败 | 钉钉导出、文本 RAG | 三种明确不支持对象进入可信排除清单；pipeline 接受排除但继续阻断真实失败 | 定向 49/49；完整 319 通过、19 跳过；旧快照 459/0 exclusions/20 failures/0 issues；用户已验收 | `docs/modules/01-dingtalk-export.md`、`docs/modules/04-rag.md` |

## 用户决定

| 决定 | 结论 | 原因与约束 |
| --- | --- | --- |
| 文档结构 | AI 文档一份；开发者文档按两个业务大模块拆分 | 避免聚合手册混杂模块内部细节 |
| 文档语言 | 中文；代码、配置、状态和表名保留英文 | 便于新人理解并能直接搜索源码 |
| 当前来源与策略 | `DINGTALK_WIKI` + `REFRESH_IF_STALE` | 其他枚举值尚未实现 |
| 当前存储 | MySQL 状态 + 本地文件 | 与现有缓存、打包和清理实现一致 |
| 定时同步首版 | Spring 配置驱动，默认关闭 | 符合当前单实例模型，避免提前引入计划表和分布式调度 |
| 导出重启恢复 | 启动时终结旧活动状态，不续跑 | 进程内线程池无法恢复原 Future；明确失败比长期假活跃更可靠 |
| RAG 首版架构 | 单实例使用嵌入式 Apache Lucene，BM25 + HNSW + RRF 已实现，reranker 待真实评测后决定 | 当前规模为每库约 300–1000 篇短文档，OpenSearch 运维成本没有收益 |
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
| RAG 基础切块边界 | 默认目标 512、硬上限 768、完整块 overlap 上限 96 token；不跨章节 | 给标题与检索保留上下文空间，优先保持表格、代码、列表的结构完整性，并让调参集中在不可变配置对象 |
| RAG 超长结构策略 | Task 6 不截断也不强拆，统一输出 `RagOversizedBlock` | 真实语料已有 58 个且类型差异明显；应按表格、代码和列表分别设计规则，避免一个通用字符串切法破坏语义 |
| RAG 类型化拆分策略 | 表格按完整行并为后续片段重复表头；围栏代码优先按空行组、再按完整代码行；列表按顶层项且嵌套内容随父项 | 重复上下文只进入 `embeddingText`，`rawMarkdown` 和 offset 始终指向真实连续原文；单个原子单位超限时不截断 |
| RAG 超长表格单元格补充 | 仍先按完整数据行拆分；仅当单行超限时选择可隔离的最长单元格，按标点或空白安全边界贪心拆分 | 不切入 HTML、反引号代码、Markdown 链接、转义字符；表头和同行短列只重复到模型上下文，无安全边界仍明确失败 |
| RAG Embedding 批处理 | 客户端声明单次最大批量；编排器默认顺序执行，首批失败后停止，不自动重试；返回成功前缀、失败位置和上游切块诊断 | 当前单机 CPU 模型和小规模语料优先可调试性；未来线上适配器可声明自己的容量，不改变编排调用方 |
| RAG 索引发布 | 全量构建不可变版本，重开验证成功后原子移动版本目录并原子替换文本 `CURRENT` 指针 | 不允许部分成功看起来像完整知识库；旧版本保留，失败时原 `CURRENT` 不变 |
| RAG 索引目录配置 | 继续放在原 `application.yml` 的 `rag.index` 下，默认 `./data/rag-index` 且关闭 | 部署时用 `RAG_INDEX_ENABLED` 和 `RAG_INDEX_ROOT_DIRECTORY` 覆盖；Java 代码不写死环境路径 |
| RAG BM25 查询 | 使用建索引时相同的 SmartCN，以 SHOULD 词项构造 BM25 查询，再用 `workspace_key` 精确 FILTER | 不引入 query parser 语法和新依赖；自然语言中的标点不会被解释成查询运算符 |
| RAG 向量查询 | 先固定 current 快照并要求查询客户端模型与 manifest 完全一致，再用 `KnnFloatVectorQuery` + `workspace_key` filter | 不同向量空间不可比较；过滤必须在 Lucene KNN 内执行，不能召回全库后在 Java 丢弃 |
| RAG 混合查询 | 同一 snapshot 内分别取 BM25/vector 候选，默认各 100，以 `rrfK=60` 的标准 RRF 按 rank 融合 | 不直接相加异构 score；保留单路候选和原始诊断，四级排序保证稳定结果；当前任一路失败则整次失败 |
| RAG 检索评测 | JSONL 每行一题，以 `workspaceKey + dentryUuid` 标注文档，可选 `chunkId`；一次 trace 计算 BM25/vector/RRF 的 HitRate、Recall、MRR | 先建立可重复质量基线再决定参数和 reranker；默认不自动调参，不用合成测试结果代替真实业务结论 |
| RAG 全链路发布闸门 | pipeline 只在源覆盖、扫描、文档切块和向量全部完整时调用 Lucene 发布器 | 保持“整批成功后原子发布”；局部可读不等于允许把残缺快照声明为完整索引 |
| RAG 源范围排除 | `.able/.amind/.dlink` 由导出端标记 `EXCLUDED` 并写入 `excludedDocuments`；RAG 允许排除但不允许真实失败 | 范围事实必须由上游生成；RAG 不根据旧失败项名称偷偷重分类，`.xlsx` 当前仍是应支持格式 |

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
| RAG 真实质量基线尚缺标注数据 | Task 13 已能计算 BM25/向量/RRF 的 HitRate、Recall 和 MRR，但仓库内只有合成 JSONL 夹具，没有用户审核过的真实问题与相关来源 | 评测框架已实现，仍不能证明默认 RRF 参数最优 | 先人工准备并审核 20–50 条真实问题，运行同一索引版本的三路报告，再决定调候选深度、`rrfK` 或进入 reranker |
| RAG 当前真实快照仍是旧报告 | 459 个文档出现位置和 20 条旧 `failedDocuments`；已核对为 19 条明确排除与 1 条 `.xlsx` 真实失败 | 新代码能分开读取和处理，但旧磁盘报告仍显示 0 exclusions/20 failures，pipeline 继续正确拒绝 | 用新版重新同步生成可信 19 条排除；修复 `.xlsx` 使 failures 为 0 后再建正式索引，不允许手改报告绕过 |
| RAG 本地 Embedding 依赖 | 启用后依赖 Ollama 进程和本机模型；当前 CPU 推理不构成生产 SLA | 默认关闭；真实 `bge-m3` 已冒烟 | 部署时检查进程、模型版本和资源，线上 adapter 另立 Task |
| RAG 本机内存余量 | 14 GiB 可见内存下，IDEA 约 3.1 GiB、Ollama 模型 runner 约 1.26 GiB，再叠加测试 JVM 曾耗尽 Windows 分页文件提交额度 | 关闭 IDEA 后真实 smoke 和完整回归通过；不是 Task 8 逻辑失败 | 本地跑真实模型时关闭高占用程序或增大系统分页文件；Maven 使用 512 MiB 堆和串行 GC |
| RAG 本地 tokenizer 资源 | 启用 token 计数时必须存在匹配摘要的 17,098,108 字节官方文件；文件不会随 Git 分发 | 默认关闭；本机文件与远端摘要已核对 | 部署流程显式下载并校验，不能关闭摘要检查 |
| RAG 全量扫描 | 每次重新读取所有 Markdown，尚无增量状态 | 当前每库 300–1000 篇可接受，未做生产性能基线 | 索引版本与提交一致性明确后再设计增量 |
| RAG 全量内存去重 | 同一次处理会持有输入正文、规范化正文和分组；超大语料会提高峰值内存 | 当前每库 300–1000 篇短文档，真实 459 篇已验证 | 规模明显增长后基于生产基线设计分批或增量处理 |
| RAG 全量 AST 解析 | 规范正文、AST、章节和块原文同时占用内存；复杂大文档节点较多 | 真实 378 篇、最长约 39K 字符已验证，未测 1000 篇峰值内存 | 最终索引链路确定后做容量基线，必要时逐文档处理并及时释放 AST |
| 文本 RAG 忽略图片语义 | Markdown 图片链接可留在正文，但图片内容不可检索 | 用户确认暂缓 OCR/图片模块 | 后续单独设计多模态 ingestion，不混入文本 Task |
| RAG 超长结构块 | Task 7 当时的 1 个超长表格单行已在 Task 8 补充中安全转换为 4 个单元格片段 | 真实语料现在 137 个结构片段、0 oversized、0 split failure | 新语料若没有安全边界或标记不完整，仍保留 `ATOMIC_PART_EXCEEDS_LIMIT`，不得硬切或静默忽略 |
| RAG 索引版本保留 | 每次成功发布保留旧的不可变 `versions/idx_*`，当前没有自动清理 | 可回看和回退，但长期运行会持续占用磁盘 | 有真实发布频率和磁盘基线后单独设计保留/清理 Task |
| RAG 原子发布文件系统 | 版本目录和 `CURRENT` 都要求文件系统支持原子移动 | 不支持时明确拒绝发布；`CURRENT` 切换失败可能留下未被引用的完整版本，但不会暴露半成品 | 部署前在目标卷运行人工发布测试；清理孤立完整版本另立 Task |
| RAG BM25 只按词匹配 | 同义表达、语义相关但无共同词的内容可能召回不到 | Task 10 明确边界；Task 11 已提供独立语义召回 | 后续用 RRF 融合，两路效果继续分别评测 |
| RAG 查询每次开 reader | 每次搜索重新打开/关闭当前不可变索引，逻辑清晰但高并发吞吐尚无基线 | BM25 真实约 98 ms；假向量 KNN 约 168 ms | 有 Controller 和并发目标后评估 reader 缓存与版本切换生命周期 |
| RAG 查询向量成本 | 每次向量召回都要调用一次 Embedding；本地 CPU 模型延迟受机器负载影响 | 三文档 smoke 中 QUERY 约 130 ms、总计约 213 ms，不是生产 SLA | 融合完成后建立 P50/P95 和并发基线，再决定缓存、线上模型或降级策略 |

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
- Task 6 定向验证：2026-08-13 使用 Java 21 和 Maven 3.8.6 运行切块规则与 domain 测试 9/9 通过，覆盖稳定性、章节边界、硬上限、完整块 overlap、结构保持、超长诊断、内容覆盖与 tokenizer 上下文冲突。
- Task 6 真实语料验证：Task 1→2→3→5→6 联合处理 378 篇规范文档，生成 3,530 个 chunk，token P50=132、P95=523、最大 767；58 个超长块按 TABLE=33、FENCED_CODE=22、LIST=3 分类，所有非空结构块都进入 chunk 或诊断。
- 最近完整回归：2026-08-13 使用 Java 21、Maven 3.8.6 和 Maven Central 运行 `mvn test`，共 259 个测试，249 通过、0 失败、0 错误、10 个条件 smoke 跳过；Task 6 真实语料 smoke 已由上面的显式命令单独验证。
- Task 7 定向验证：2026-08-13 使用 Java 21 和 Maven 3.8.6 运行切块规则与 domain 测试 17/17 通过，覆盖表格、代码空行组/逐行退化、列表、真实区间、重复模型上下文、稳定性和原子单位失败诊断。
- Task 7 真实语料验证：处理 378 篇规范文档，生成 3,663 个 chunk，P50=136、P95=582、最大 768；57 个原超长结构转换为 133 个片段，策略统计为表格 75、代码 52、列表 6；1 个表格单行进入 `ATOMIC_PART_EXCEEDS_LIMIT`。
- 最近完整回归：2026-08-13 使用 Java 21、Maven 3.8.6 运行 `mvn test`，共 267 个测试，257 通过、0 失败、0 错误、10 个条件 smoke 跳过；Task 7 真实语料 smoke 已由显式命令单独验证。
- Task 8 定向验证：组件与新领域对象 9/9 通过；覆盖稳定分批、只使用 `DOCUMENT`、失败即停、无半批提交、重复 ID 拒绝、状态约束和不可变数据。容量用例对 3,663 个 chunk、batchSize=8 断言准确执行 458 次客户端调用。
- Task 8 真实链路：关闭 IDEA 后，Task 1→2→3→5→6/7→8 对真实快照生成 3,663 个 chunk，抽取 2 条不超过 128 token 的真实 chunk，以 batchSize=1 顺序执行 2 批；返回 2 个 1024 维向量、合计 42 tokens、编排耗时约 3.2 秒，并保留 1 个 oversized 与 1 个 split failure。
- 最近完整回归：2026-08-13 使用 Java 21、Maven 3.8.6、512 MiB 测试堆和串行 GC 运行 `mvn test`，共 277 个测试，266 通过、0 失败、0 错误、11 个条件 smoke 跳过；Task 8 真实 smoke 已单独显式验证。
- Task 8 超长表格补充定向验证：切块规则与 domain 22/22 通过，覆盖闭合/畸形 HTML、反引号代码、Markdown 链接目标、转义管道、无首尾竖线表格、多数据行连续 offset、稳定结果和无安全边界失败；批处理组件与 domain 9/9 继续通过。容量契约更新为 3,667 条、batchSize=8、459 批，前 458 批各 8 条、末批 3 条。
- Task 8 超长表格补充真实验证：378 篇规范文档生成 3,667 个 chunk，P50=136、P95=582、最大 768；58 个超长结构全部安全转换为 137 个片段，策略为表格行 75、表格单元格 4、代码 52、列表 6；0 oversized、0 split failure。真实 Embedding 小样本返回 2 个 1024 维向量、42 tokens、约 2.0 秒，且上游诊断均为 0。
- 最近完整回归：2026-08-13 使用 Java 21、Maven 3.8.6、512 MiB 测试堆和串行 GC 运行 `mvn test`，共 282 个测试，271 通过、0 失败、0 错误、11 个条件 smoke 跳过；切块与真实 Ollama smoke 已分别显式启用验证。
- Task 9 定向验证：`RagIndexConfigurationTests` 与 `RagLuceneIndexPublisherTests` 共 8/8 通过；覆盖默认关闭与可移植路径、部署路径绑定、文本/向量/来源可重开、知识库精确过滤、第二版本切换、旧版本保留，以及不完整 Embedding、ID 错位、缺少来源、上游诊断的发布拒绝。
- Task 9 真实容量验证：Task 1→7 对真实 exported 得到 378 篇规范文档、459 条来源和 3,667 个 chunk；使用按 chunk ID 确定生成的 3,667 个 1024 维测试向量发布到 JUnit 临时目录，最后一次约 3.53 秒完成。重开后文档/向量数、维数、manifest 反序列化、`CURRENT` 和知识库过滤字段全部通过；该测试不调用 Ollama，也不污染正式索引目录。
- 最近完整回归：2026-08-13 使用 Java 21、Maven 3.8.6、768 MiB 测试堆和串行 GC运行 `mvn test`，共 298 个测试，285 通过、0 失败、0 错误、13 个条件 smoke 跳过；`git diff --check` 通过。Lucene 仅提示可选的 `jdk.incubator.vector` 性能优化，未作为正确性前提。
- Task 10 定向验证：`RagBm25RetrieverTests` 6/6 通过，覆盖中文召回与元数据、多知识库过滤、topK、稳定排序、无分词结果、输入限制、无 current、坏 manifest 和 current 版本切换。首轮夹具因“旧版本/新版本”共享“版本”词产生预期 BM25 命中，改用互不共享词后版本切换断言通过。
- Task 10 真实语料验证：真实 378 篇规范文档、3,667 chunk 在 JUnit 临时索引中查询“白盒测试”，指定 `workspaceKey=软件部_AI应用` 返回稳定 top 10，首条分数 7.0131，查询约 98 ms；全部命中至少有一个来源属于指定知识库。测试使用假向量且不调用 Ollama，只验证 BM25。
- 最近完整回归：2026-08-14 使用 Java 21、Maven 3.8.6、768 MiB 测试堆和串行 GC 运行 `mvn test`，共 305 个测试，291 通过、0 失败、0 错误、14 个条件 smoke 跳过；Task 10 真实 smoke 已单独显式验证。
- Task 11 定向验证：`RagVectorRetrieverTests` 6/6 与 `RagBm25RetrieverTests` 6/6 联合通过，覆盖单次 QUERY Embedding、向量排序、主/次来源 workspace 过滤、topK、模型声明/结果错配、错误用途、上游失败、无 current、坏 manifest 和 current 版本切换。
- Task 11 真实容量验证：真实 378 篇规范文档、3,667 chunk 使用确定性 1024 维向量发布到临时索引；指定 `workspaceKey=软件部_AI应用` 返回稳定 top 10，目标 chunk 第一、score 1.0000、完整检索约 168 ms，全部命中有指定知识库来源。
- Task 11 真实模型验证：本机 Ollama `bge-m3` 为三篇小文档生成 DOCUMENT 向量并对问题生成 QUERY 向量；数据库恢复文档第一、score 0.8746、13 query tokens、Embedding 约 130 ms、总计约 213 ms。
- 最近完整回归：2026-08-14 使用 Java 21、Maven 3.8.6、768 MiB 测试堆和串行 GC 运行 `mvn test`，共 313 个测试，297 通过、0 失败、0 错误、16 个条件 smoke 跳过；Task 11 两个真实 smoke 已分别显式验证。
- Task 12 定向验证：`RagHybridRetrieverTests` 8/8、`RagBm25RetrieverTests` 6/6、`RagVectorRetrieverTests` 6/6，共 20/20；覆盖精确 RRF、raw score 隔离、单路候选、四级排序、topK、workspace、纯标点、非法参数、严格失败和 current 切换。
- Task 12 真实容量验证：真实 378 篇规范文档、3,667 chunk 在临时索引中返回 Top 10；首条同时为 BM25/vector rank 1，RRF 0.032787，总查询约 114 ms，全部命中包含指定 `软件部_AI应用` 来源。
- Task 12 真实模型验证：本机 Ollama `bge-m3` 将数据库恢复 chunk 同时排在两路第一，RRF 0.032787、13 query tokens、Embedding 约 130 ms、总计约 232 ms。
- 最近完整回归：2026-08-14 使用 Java 21、Maven 3.8.6、768 MiB 测试堆和串行 GC 运行 `mvn test`，共 316 个测试，299 通过、0 失败、0 错误、17 个条件 smoke 跳过；Task 12 两个真实 smoke 已分别显式验证。
- Task 13 定向验证：`RagEvaluationDatasetReaderTests` 5/5、`RagEvaluationMetricsCalculatorTests` 1/1、`RagRetrievalEvaluatorTests` 3/3，并联合 Task 10–12 的 20 个检索回归，共 29/29。覆盖 JSONL/BOM/UTF-8/重复与坏标注、手算三项指标、任意来源匹配、每题一次 Query Embedding、三路同版本和错误 case ID。
- 最近完整回归：2026-08-14 使用 Java 21、Maven 3.8.6、768 MiB 测试堆和串行 GC运行 `mvn clean test`，共 326 个测试，308 通过、0 失败、0 错误、18 个条件 smoke 跳过；新增的真实索引评测 smoke 因没有外部问题集和索引路径按设计跳过。
- Task 14 定向验证：`RagIndexBuildPipelineTests` 7/7；联合 Task 1–9 的读取、规范化、解析、切块、Embedding 与 Lucene 测试共 66/66。覆盖成功报告、精确去重来源数，以及 null 输入、覆盖失败、扫描 issue、超长结构、Embedding 失败和意外阶段错误；所有已发布基线在后续失败后保持原 `CURRENT`。
- Task 14 真实闸门验证：显式读取 `C:\Users\Administrator\Desktop\output\exported` 并指定 `C:\rag-index` 后，约 2 秒返回 `RAG_INDEX_PIPELINE_INCOMPLETE: Snapshot reports 20 source coverage failures`；失败发生在 Embedding 和发布前，磁盘确认没有创建索引根目录或 `CURRENT`。
- 最近完整回归：2026-08-14 使用 Java 21、Maven 3.8.6、768 MiB 测试堆和串行 GC运行 `mvn clean test`，共 334 个测试，315 通过、0 失败、0 错误、19 个条件 smoke 跳过；Task 14 真实构建 smoke 默认按路径条件跳过。
- Task 15 定向验证：范围策略、导出状态与 H2 Mapper、Planner、Worker、进度、可读快照报告、RAG 快照读取和 pipeline 联合共 49/49；覆盖大小写扩展名、旧/新报告、排除通过、真实失败阻断和无策略依据的伪排除拒绝。
- Task 15 真实只读验证：当前旧 exported 返回 459 个文档、0 条排除、20 条覆盖失败、0 issue；没有调用钉钉、修改报告或写正式索引。
- 最近完整回归：2026-08-14 使用 Java 21、Maven 3.8.6、768 MiB 测试堆和串行 GC 运行 `mvn clean test`，共 338 个测试，319 通过、0 失败、0 错误、19 个条件 smoke 跳过。
- 容量命令：`mvn -Dsmoke.enabled=true -Dsmoke.doc-count=1000 -Dtest=DingtalkExportCapacitySmokeTests test`。
- 尚未验证：Task 16 物理文件成功下载、零失败完整快照、生产多实例并发、真实网络故障和生产性能基线。
- 人工验收：2026-08-14 已在真实钉钉租户、MySQL 和桌面输出目录执行 Task 16，但结果因组织授权不足为部分成功，不能作为完成验收。

## 恢复上下文时必须读取

- 入口：`README.md`、`pom.xml`、`src/main/resources/application.yml`。
- 当前 Task 文档：`docs/modules/04-rag.md`；上游 exported 契约见 `docs/modules/01-dingtalk-export.md`，既有交付与定时模块分别见 `docs/modules/02-document-delivery.md`、`docs/modules/03-scheduled-sync.md`。
- 关键代码：Task 15 上游见 `DingtalkDocumentScopePolicy`、`DingtalkDocumentIncrementalPlanner`、`DingtalkDocumentExportWorker` 和 `ReadableDocumentSnapshotPublisher`；RAG 见 `RagSnapshotReader`、`RagSourceExclusion`、`RagSnapshotScanResult`、`RagIndexBuildPipeline` 和 `RagIndexBuildReport`。
- 数据：`src/main/resources/db/migration/V1__*.sql` 至 `V9__*.sql`、`src/main/resources/mapper/*.xml`。
- 测试：`src/test/java/com/example/dataplatform`。
- 下一步前确认：Task 15 已验收并提交；Task 16 代码和自动测试已完成，但真实验收被 `orgAuthLevelNotEnough` 阻塞并以 WIP 推送。恢复时先确认钉钉组织授权是否已调整，再重跑同一真实同步；不得直接开始 Task 17 或发布正式索引。

## 2026-08-10 可读目录镜像事实

- 当前导出同时维护两种本地视图：`cache` 是不可变规范缓存，数据库 `local_path` 和 ZIP 交付继续读取它；`exported` 是按钉钉知识库层级组织、供人工浏览的最新快照。
- `exported/<workspace>` 支持多个知识库；子目录 Job 只替换自己的子树。`SUCCESS` 与增量 `SKIPPED` 文档进入镜像；`EXCLUDED` 写入 `_export-report.json.excludedDocuments`，真实 `FAILED` 写入 `failedDocuments`，二者都不复制旧正文。
- 发布器校验缓存边界、manifest、符号链接和目标路径，使用工作区锁、完整 staging、旧快照备份及失败恢复。它不删除输出根目录下历史遗留的旧可读目录。
- 定时配置中的祖先/后代重叠路径会保留祖先并跳过冗余后代；比较按完整路径段进行，不会把 `A/1` 当成 `A/10` 的祖先。
- 当前限制：空钉钉目录未被持久化，无法出现在 `exported`；真实钉钉、生产 MySQL 和桌面输出仍需人工端到端验收。
- 自动化验证：2026-08-10 使用 Java 21、Maven 3.9.9 执行全量 `mvn test`，共 189 个测试，188 通过、0 失败、0 错误、1 个容量 smoke 默认跳过。
- 关键代码：`ReadableDocumentSnapshotPublisher`、`DingtalkMarkdownExportServiceImpl`、`DingtalkScheduledSyncService`。关键测试：`ReadableDocumentSnapshotPublisherTests`、`DingtalkMarkdownExportServiceImplTests`、`DingtalkScheduledSyncServiceTests`。

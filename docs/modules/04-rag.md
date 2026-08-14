# 文本 RAG 模块开发者文档

## 1. 模块在完整链路中的位置

项目已经能把钉钉知识库导出为本地 `exported` 可读快照。文本 RAG 模块从这份快照开始工作，规划链路如下：

```text
钉钉 Wiki
  -> dingtalk 导出与 exported 快照
  -> RAG ingestion 快照读取（Task 1 已实现）
  -> rag.processing 保守规范化与精确去重（Task 2 已实现）
  -> rag.processing Markdown 结构解析（Task 3 已实现）
  -> rag.client Embedding 模型适配边界（Task 4 已实现）
  -> rag.component 官方 tokenizer 精确计数（Task 5 已实现）
  -> rag.component 基础结构化切块（Task 6 已实现）
  -> rag.component 超长结构类型化拆分（Task 7 已验收）
  -> rag.component Embedding 顺序批处理（Task 8 已验收）
  -> rag.index Lucene 文本/向量全量索引与原子发布（Task 9 已验收）
  -> rag.pipeline 全链路完整性检查与构建编排（Task 14 已验收，Task 15 区分排除与失败）
  -> rag.retrieval SmartCN/BM25 文本召回（Task 10 已验收）
  -> rag.retrieval 查询 Embedding + Lucene KNN 向量召回（Task 11 已验收）
  -> rag.retrieval RRF 混合融合（Task 12 已验收）
  -> rag.evaluation 三路离线检索质量评测（Task 13 已验收）
  -> rag.rerank 精排（未实现）
  -> rag.answer 上下文组装与回答（未实现）
  -> rag.evaluation 回答质量评测（未实现）
```

ingestion 是导出文件格式与后续 RAG 算法之间的边界，processing 先把多个出现位置收敛成不重复的规范文档，再把一整篇 Markdown 识别成章节和原始结构块。代码没有为了这些纯 Java 操作硬建 `Service/Impl`：`RagSnapshotReader` 负责读取，`RagDocumentCanonicalizer` 负责规范化和精确去重，`RagMarkdownSegmenter` 负责结构解析，`rag.domain` 单独保存数据契约。Task 4 建立 `RagEmbeddingClient` 统一模型接口，Task 5 提供 `RagTokenCounter` 计数边界，Task 8 由 `RagChunkEmbeddingProcessor` 把合法 chunk 按客户端容量顺序送入模型，Task 9 再由 `RagLuceneIndexPublisher` 将完整 chunk、向量和来源发布为不可变 Lucene 版本。Task 14 的 `RagIndexBuildPipeline` 首次把 Task 1–9 串成一个直接方法，并在任何源覆盖、扫描、切块或向量缺口时阻止调用发布器；Task 15 允许导出端明确声明的范围排除通过闸门，但真实覆盖失败仍然阻断。Task 10/11 分别由 `RagBm25Retriever` 和 `RagVectorRetriever` 从同类 current 快照做知识库过滤召回，Task 12 用 RRF 融合，Task 13 用 JSONL 标注集比较三路 HitRate、Recall 和 MRR。本地或线上模型的 HTTP 差异仍留在模型适配器中。当前没有自动触发、rerank、Controller 或回答，评测报告也不是最终答案。

## 2. 当前范围

Task 1 实现只读 ingestion：

- 输入是包含多个知识库目录的 `exported` 根目录。
- 每个知识库目录的物理名称是稳定的 `workspaceKey`；报告里的 `workspaceName` 是展示名称。
- 同时存在物理 `README.md` 和 `manifest.json` 的目录才会成为有效文档。
- 正文按 UTF-8 读取，并对原始 UTF-8 字节计算 SHA-256。
- `references` 下的每次引用都保留为独立文档出现位置，并记录直接父文档和引用深度。
- `_export-report.json` 中的 `excludedDocuments` 转换为结构化的主动排除项，`failedDocuments` 转换为必须处理的源覆盖缺口。
- 单篇坏文档被跳过并产生 `RagSnapshotIssue`，其他文档继续读取。

Task 2 在内存中处理 Task 1 返回的 `List<RagSourceDocument>`：

- 只删除正文开头的一个 BOM，并把 `CRLF` 或单独 `CR` 统一成 `LF`。
- HTML、表格、代码块、图片链接、标题、空行、尾随空格和其他 Markdown 内容原样保留。
- 对规范化后的 UTF-8 文本计算 SHA-256，只有哈希相同且全文也相同才合并。
- 合并依据是正文而不是 UUID：不同 UUID 的相同正文会合并，同一 UUID 的不同正文不会合并。
- 合并后保留所有不同来源，并确定一个稳定的主来源供后续引用展示。

Task 3 在内存中处理 Task 2 返回的 `List<RagCanonicalDocument>`：

- 用 Markdown AST 识别 ATX/Setext 标题、段落、列表、引用、表格、围栏/缩进代码、HTML 和分隔线。
- 根据标题级别建立 `headingPath`，例如 `系统部署 > Linux > Docker`。
- 每个章节和块保存原文字符区间与原始 Markdown，不重新渲染正文。
- AST 节点之间的空白显式保存为 `BLANK_LINES`；解析器未分类但真实存在的字符保存为 `OTHER`。
- 空文档和无标题文档也产生确定结果；文档、章节和块输出顺序与 ID 稳定。
- 所有章节可逐字符拼回整篇正文，所有块可逐字符拼回所属章节。

Task 4 提供可替换的 Embedding 模型调用边界：

- `RagEmbeddingClient` 是调用方唯一依赖的接口，提供当前模型信息和批量 `embed` 方法。
- 当前适配器 `OllamaEmbeddingClient` 调用本机或指定地址的 Ollama `/api/embed`，默认模型是 `bge-m3`。
- 默认配置为 `enabled=false`，所以普通应用启动不要求电脑已启动 Ollama；只有明确启用时才创建客户端 Bean。
- `DOCUMENT` 表示被索引的文档文本，`QUERY` 表示用户查询。Ollama 的 `bge-m3` 当前走相同接口，但该语义会原样保存在结果中，未来适配需要不同指令或端点的线上模型时不必修改调用方。
- 当前校验每批输入非空、数量不超过 8、返回顺序和输入一致、每个向量恰好 1024 维且全部为有限数值。
- `truncate=false` 是强制约束。文本超过模型上下文时请求必须明确失败，不能静默砍掉后半段；真正的尺寸控制仍由后续切块 Task 负责。
- `OPENAI_COMPATIBLE` 仅保留类型和配置扩展点，Task 4 没有实现线上请求适配器；现在选择它会以配置错误明确阻止启动。

Task 5 提供与当前模型一致的本地 token 计数边界：

- `RagTokenCounter` 是调用方接口；`BgeM3TokenCounter` 是当前唯一实现。调用方传入一条文本和 `DOCUMENT/QUERY` 用途，得到模型名、实际 token 数和 8192 上下文上限。
- 计数使用 `BAAI/bge-m3` 官方 `tokenizer.json`，包含模型实际加入的 `<s>`、`</s>` 两个特殊 token；中文、英文、中英混合、Markdown 表格和代码围栏均与 Ollama 实际计数校准一致。
- 日常计数只执行 tokenizer，不调用 `/api/embed`，因此不会为了知道长度而计算 1024 维向量，也不会受到 Ollama 批量响应只有合计 token 数的限制。
- tokenizer 默认关闭；只有 `rag.tokenization.enabled=true` 时 Spring 才创建 Bean。普通启动不要求本地存在 17 MiB tokenizer 文件。
- 文件放在 Git 忽略的 `.rag-models/bge-m3/tokenizer.json`，加载前必须是非符号链接普通文件、大小不超过 64 MiB，且 SHA-256 等于固定官方摘要。
- DJL 加载参数显式设置 `truncation=false` 和 `modelMaxLength=8192`。这不是让超长输入合法，而是确保计数器能先得到真实完整长度，再由调用方根据 `exceedsContext()` 决定拆分；不会在 512 或 8192 处静默截断。
- Task 5 只造“尺子”，不决定检索块应为多少 token、如何 overlap、标题是否重复注入或超长表格怎样拆分。这些属于后续最终切块 Task。

Task 7 在 Task 6 的超长诊断位置加入三类安全拆分：表格按数据行、围栏代码按空行组或代码行、列表按顶层项。Task 8 只批量生成合法 chunk 的向量并保留上游诊断；其补充加固只为“单个表格数据行仍超限”增加安全单元格拆分。Task 9 负责 Lucene 全量落盘和版本发布，Task 14 在其上方增加严格全链路编排，Task 10/11/12 分别完成 BM25、向量和 RRF，Task 13 评测三路排名。当前仍不负责自动监听 exported、定时构建、进一步清洗、模糊/语义去重、Embedding 重试/并发、增量索引、旧版本清理、精排、回答、自动调参、nDCG、报告持久化、数据库状态、Controller、权限、OCR、图片理解和多模态。Task 4/5/9 使用 Spring 条件配置装配底层组件；pipeline 和其余 RAG 组件都是直接构造的纯 Java 方法，没有创建业务 `Service/Impl` 或 HTTP 接口。

## 3. exported 目录怎样被解释

一个最小输入示例如下：

```text
exported/
  workspace-a/
    _export-report.json
    使用说明.adoc/
      README.md
      manifest.json
      assets/                       # 不进入正文扫描
      attachments/                  # 不进入正文扫描
      references/
        设计方案/
          README.md
          manifest.json
          references/
            细节说明/
              README.md
              manifest.json
```

扫描器只把 `exported` 的直接子目录当作知识库。遍历知识库时不跟随符号链接，不进入名为 `assets` 或 `attachments` 的目录，但会继续进入 `references`。目录中只出现 `README.md` 或只出现 `manifest.json` 时，扫描器认为这是不完整文档，记录问题后跳过。

引用关系按“直接引用者”保存：上例中的“设计方案”父 UUID 是“使用说明”的 UUID，引用深度为 1；“细节说明”父 UUID 是“设计方案”的 UUID，深度为 2。这样后续回答可以准确展示内容来自哪一层引用。

## 4. Java 数据契约

### 4.1 `RagSourceDocument`

`RagSourceDocument`、`RagSourceExclusion`、`RagSourceCoverageFailure`、`RagSnapshotIssue` 和 `RagSnapshotScanResult` 位于 `rag/domain/internal`；问题枚举位于 `rag/domain/enums`。这些对象只表达 RAG 读取结果，不包含文件遍历方法。

每个可读取的文档出现位置对应一个 `RagSourceDocument`：

| 字段 | 含义 |
| --- | --- |
| `workspaceKey` | `exported` 下知识库目录的物理名称，用于稳定区分多个知识库 |
| `workspaceName` | `_export-report.json` 中的人类可读名称；没有有效报告时回退为 `workspaceKey` |
| `dentryUuid` | `manifest.json` 中的钉钉文档 UUID |
| `docName` | `manifest.json` 中的原始文档名称 |
| `relativePath` | 相对知识库根目录、统一使用 `/` 的出现位置 |
| `markdown` | `README.md` 的完整 UTF-8 文本 |
| `contentHash` | `README.md` 原始字节的 64 位小写 SHA-256 十六进制摘要 |
| `reference` | 是否位于另一篇文档的 `references` 子树中 |
| `parentDentryUuid` | 直接父文档 UUID；父文档损坏时可能为空并同时产生 issue |
| `referenceDepth` | 顶层文档为 0，一级引用为 1，依次递增 |
| `sourceWarnings` | `manifest.json` 的 `warnings` 字符串列表 |
| `sourceDirectory` | 本次读取所对应的绝对物理目录，供排障和后续读取同目录资源使用 |

对象列表不可修改，`sourceWarnings` 也会防御性复制。ingestion 不根据 `contentHash` 去重：相同内容位于不同路径或不同知识库时仍产生多个对象，随后才由 `RagDocumentCanonicalizer` 合并。这个边界使读取数量能够反映快照真实出现位置，去重数量也能单独观测。

### 4.2 `RagSourceExclusion` 与 `RagSourceCoverageFailure`

`_export-report.json` 的每个 `excludedDocuments` 条目会转换为 `RagSourceExclusion`，保存知识库、UUID、文档名、原始路径、原因码和扩展名。它表示上游已根据明确策略判定该对象不属于当前文本 RAG 范围，可以被 pipeline 接受并计入报告。

每个 `failedDocuments` 条目仍转换为 `RagSourceCoverageFailure`，保存知识库、UUID、文档名、原始路径和导出错误码。它不是扫描器自身错误，而是告诉后续系统：“源知识库中存在本应导出的文档，但当前快照没有可检索正文。”任何一条都会继续阻断完整索引构建。旧报告没有 `excludedDocuments` 时按空列表兼容，RAG 不会根据失败项的文件名自行重新分类。

### 4.3 `RagSnapshotIssue`

issue 表示读取快照时发生的局部问题。`RagSnapshotIssueCode` 当前包含：

- `SYMBOLIC_LINK_SKIPPED`：发现符号链接，未跟随。
- `INCOMPLETE_DOCUMENT`：`README.md` 与 `manifest.json` 没有同时存在且均为普通文件。
- `DOCUMENT_TOO_LARGE`：Markdown 超过 2 MiB。
- `DOCUMENT_READ_FAILED`：正文无法读取或不是合法 UTF-8。
- `INVALID_MANIFEST`：manifest 不是合法对象、缺少关键字符串或 warnings 格式错误。
- `PARENT_DOCUMENT_UNAVAILABLE`：引用正文可读，但直接父文档没有成功转换。
- `INVALID_EXPORT_REPORT`：导出报告不是预期 JSON 结构。

每条 issue 都带有 `workspaceKey`、相对路径和可读消息，问题定位不需要重新猜目录。

### 4.4 `RagSnapshotScanResult`

一次扫描返回四组不可修改列表：`documents`、`sourceExclusions`、`coverageFailures` 和 `issues`。四组结果都按知识库与路径确定性排序，因此同一快照重复扫描不会因为文件系统枚举顺序不同而改变后续索引输入顺序。`sourceExclusions` 可以非空；`coverageFailures` 和 `issues` 必须为空，pipeline 才会继续。

### 4.5 Task 2 的数据对象

Task 2 新增三个位于 `rag/domain/internal` 的纯数据 record：

| 对象 | 职责 |
| --- | --- |
| `RagDocumentSource` | 保存规范文档的一个来源位置；不重复保存 Markdown，只保留知识库、UUID、路径、引用关系、warnings、物理目录和 Task 1 原始内容哈希 |
| `RagCanonicalDocument` | 保存规范化 Markdown、规范化内容哈希、主来源和全部不同来源；当前 `documentId` 等于规范化内容哈希 |
| `RagCanonicalizationResult` | 保存规范文档不可变列表，以及输入出现数、规范文档数和重复出现数 |

`duplicateOccurrences` 始终等于 `inputOccurrences - canonicalDocuments`。所有 record 都在构造时检查必填字段和计数关系，并对列表做防御性复制。规范文档至少有一个来源，`primarySource` 必须同时存在于 `sources` 中。

### 4.6 Task 3 的数据对象

Task 3 新增四个纯数据 record 和一个枚举：

| 对象 | 职责 |
| --- | --- |
| `RagSegmentedDocument` | 保存原始 `RagCanonicalDocument` 和解析后的章节；来源仍通过规范文档访问，不重复复制 |
| `RagMarkdownSection` | 保存章节稳定 ID、文档 ID、顺序、标题路径、起止字符位置、原始 Markdown 和结构块 |
| `RagMarkdownBlock` | 保存块稳定 ID、章节内顺序、类型、起止字符位置和原始 Markdown |
| `RagSegmentationResult` | 保存结构化文档列表和输入文档、输出文档、章节、块的统计数 |
| `RagMarkdownBlockType` | 区分标题、段落、列表、引用、表格、两类代码、HTML、分隔线、空白和其他内容 |

`RagMarkdownBlockType` 的值为 `HEADING`、`PARAGRAPH`、`LIST`、`BLOCK_QUOTE`、`TABLE`、`FENCED_CODE`、`INDENTED_CODE`、`HTML`、`THEMATIC_BREAK`、`BLANK_LINES` 和 `OTHER`。所有结果列表不可修改。章节和块 ID 使用文档 ID、区间、顺序等稳定字段计算 SHA-256；同一输入重复解析得到相同 ID。

### 4.7 Task 4 的模型对象

Task 4 的接口位于 `rag/client`，输入类型和提供方类型位于 `rag/domain/enums`，返回数据位于 `rag/domain/internal`：

| 对象 | 职责 |
| --- | --- |
| `RagEmbeddingClient` | 屏蔽模型部署方式，暴露 `model()`、单次最大容量 `maxBatchSize()` 与 `embed(inputs, inputType)`；线上 adapter 可声明不同容量 |
| `RagEmbeddingModel` | 固化本次客户端使用的 provider、模型名称和向量维数 |
| `RagEmbeddingVector` | 保存输入序号和向量值；构造及读取时复制 `float[]`，避免调用方篡改结果 |
| `RagEmbeddingResult` | 保存模型、输入用途、按输入顺序排列的向量、输入数、模型统计的 token 总数和本次耗时 |
| `RagEmbeddingProviderType` | 当前包含可用的 `OLLAMA` 和尚未实现的 `OPENAI_COMPATIBLE` |
| `RagEmbeddingInputType` | 区分用于建索引的 `DOCUMENT` 与用于检索的 `QUERY` |

`RagEmbeddingResult` 会再次核对向量数量、连续的 `inputIndex` 和模型维数。Ollama 返回的 `prompt_eval_count` 在批量请求中是整批文本的合计值，不是每条文本各自的 token 数，也不是可供切块复用的独立 tokenizer。

### 4.8 Task 5 的 token 对象

Task 5 的接口与实现位于 `rag/component`，结果位于 `rag/domain/internal`：

| 对象 | 职责 |
| --- | --- |
| `RagTokenCounter` | 向后续切块调用方统一暴露 `count(text, inputType)`，并通过 `close()` 释放本地原生 tokenizer |
| `BgeM3TokenCounter` | 校验并加载本地官方文件，序列化访问 DJL 原生 tokenizer，返回包含特殊 token 的精确计数 |
| `RagTokenCount` | 保存模型名、输入用途、实际 token 数和模型上下文上限；`exceedsContext()` 直接判断是否超限 |
| `RagTokenizationProperties` | 保存开关、模型、文件路径、预期 SHA-256 和最大上下文；默认关闭且不写入 `application.yml` |
| `RagTokenizationConfiguration` | 仅在 `rag.tokenization.enabled=true` 时创建计数器，并在 Spring 关闭时释放资源 |

`RagTokenCount` 要求模型名非空、用途存在、计数和上下文均为正数。`inputType` 当前不会改变 `bge-m3` 的 tokenizer 算法，但必须继续传递；未来若线上模型对查询和文档添加不同前缀，调用边界无需重做。

### 4.9 Task 6 的切块对象

Task 6 的算法位于 `rag/component`，输入输出对象位于 `rag/domain/internal`：

| 对象 | 职责 |
| --- | --- |
| `RagTextChunker` | 消费 Task 3 的结构结果并调用 Task 5 的计数器，按章节和完整 Markdown 块组装模型输入 |
| `RagChunkingOptions` | 保存目标 512、硬上限 768 和 overlap 上限 96 token；规则不可变且构造时校验 |
| `RagTextChunk` | 保存 `embeddingText`、精确 token 数、原文、字符区间、章节、标题路径、全部 block ID 与 overlap block ID |
| `RagOversizedBlock` | 保存无法在保持完整结构时放入 768 token 的单块及其类型、位置、原文和所需 token 数 |
| `RagChunkingResult` | 汇总 chunk、超长诊断以及输入文档、章节和块统计 |

Task 7 新增 `component/splitter` 方法目录与纯数据对象：

| 对象 | 职责 |
| --- | --- |
| `RagStructuredBlockSplitter` | 根据 `TABLE/FENCED_CODE/LIST` 分派到具体拆分方法；其他类型返回不支持诊断 |
| `RagMarkdownTableSplitter` | 保留完整表头和分隔行，按完整数据行分组；后续片段只在模型文本中重复表头 |
| `RagMarkdownTableCellSplitter` | 仅在完整数据行仍超限时选择可隔离的最长单元格，并在标点或空白安全边界内贪心拆分 |
| `RagFencedCodeSplitter` | 保留开闭围栏和语言标识，优先按空行组，过大时退化为完整代码行 |
| `RagMarkdownListSplitter` | 按顶层列表项分组，缩进的嵌套项和续行跟随父项 |
| `RagBlockFragment` | 只保存原 block ID、片段序号、真实字符区间、拆分策略和模型前后缀，不包含业务方法 |
| `RagBlockSplitFailure` | 保存无法安全拆分的原因、尝试策略、实际 token 与说明 |
| `RagBlockSplitResult` | 以不可变结果表达“多个合法片段”或“一个明确失败”，两者不能同时出现 |

`embeddingText` 是未来送给 `RagEmbeddingClient` 的字符串，格式为 `Heading path: <标题路径>\n\n<原始 Markdown>`；无标题章节使用文档名。`rawMarkdown` 保留实际结构块原文，便于展示和问题定位。两者分开后，检索可以获得标题语境，同时引用仍能回到真实原文。

### 4.10 Task 8 的批量向量对象

Task 8 的编排方法位于 `rag/component`，纯结果对象位于 `rag/domain/internal`：

| 对象 | 职责 |
| --- | --- |
| `RagChunkEmbeddingProcessor` | 消费一个 `RagChunkingResult`，只抽取每个 chunk 的 `embeddingText`，按客户端上限顺序调用 `DOCUMENT` Embedding |
| `RagChunkEmbedding` | 保存稳定 `chunkId`、原输入序号和向量数组；构造与读取都复制数组并拒绝非有限数值 |
| `RagEmbeddingBatchFailure` | 保存失败批次序号、失败批次在全局输入中的起点、该批 chunk ID、公共错误码和安全消息 |
| `RagChunkEmbeddingResult` | 保存模型、成功向量前缀、上游 oversized/split failure、失败批次、批次数、token 合计、耗时和完成状态 |

完成结果必须覆盖所有输入，且不能带失败批次。未完成结果必须恰好尝试过一个失败批次；失败批次编号等于成功批次数，失败起点等于已完成向量数。因此调用方拿到部分结果时可以确定它只包含连续完成前缀，不会混入失败批次中的半批向量。所有集合不可修改，向量维数必须等于模型维数。

### 4.11 Task 9 的索引对象

Task 9 的方法位于 `rag/index`，配置位于 `config`，纯数据对象仍位于 `rag/domain/internal`：

| 对象 | 职责 |
| --- | --- |
| `RagLuceneIndexPublisher` | 校验 Task 6–8 的完整结果，在 staging 中全量写索引，重开核对后原子发布版本并切换 `CURRENT` |
| `RagLuceneDocumentFactory` | 把一个 `RagTextChunk`、对应 `RagChunkEmbedding` 和规范文档来源映射为一个 Lucene `Document` |
| `RagIndexProperties` | 保存 `enabled` 和索引根目录；默认关闭，默认相对路径为 `data/rag-index` |
| `RagIndexConfiguration` | 仅在 `rag.index.enabled=true` 时把发布器注册为 Spring Bean |
| `RagIndexedSource` | 把文件系统 `Path` 转为可稳定写入 JSON 的来源快照，同时保留知识库、路径、UUID、引用层级、warning 与原始哈希 |
| `RagIndexManifest` | 保存 schema、版本 ID、创建时间、模型、chunk/向量/文档/来源数量和 prompt token 总数 |
| `RagIndexPublication` | 返回已发布 manifest、不可变版本目录和 `CURRENT` 文件位置 |

一个 chunk 对应一个 Lucene document。`embedding_text` 使用 `SmartChineseAnalyzer` 建倒排索引，为后续 BM25 留入口；`embedding_vector` 使用 `KnnFloatVectorField`、`FLOAT32` 和 cosine similarity 建 HNSW 向量字段。`chunk_id`、`document_id`、章节、offset、token、原始 Markdown 与内容哈希可回溯；每个来源的 `workspace_key`、`workspace_name`、`source_path`、`dentry_uuid`、`doc_name` 都以精确 `StringField` 重复写入，因此一个去重文档同时属于多个知识库时，后续能在任一来源知识库下过滤命中。完整主来源与全部来源另以 JSON 存储，避免展示时丢失引用语义。

`application.yml` 中的配置为：

```yaml
rag:
  index:
    enabled: ${RAG_INDEX_ENABLED:false}
    root-directory: ${RAG_INDEX_ROOT_DIRECTORY:./data/rag-index}
```

默认关闭意味着应用启动不会创建发布器，也不会创建目录。部署时用环境变量设置开关和根目录，不需要修改 Java；相对默认值以应用工作目录为基准。不要把索引目录放进 `exported`，也不要让两个独立应用实例同时把它当作可共享的分布式索引。

### 4.12 Task 10 的 BM25 检索对象

Task 10 的方法位于 `rag/retrieval`，纯输入输出对象位于 `rag/domain/internal`：

| 对象 | 职责 |
| --- | --- |
| `RagBm25Retriever` | 解析 `CURRENT`，校验 manifest 和文档数，用 SmartCN 分析查询并执行 BM25 + workspace filter，最后恢复完整存储元数据 |
| `RagTextSearchRequest` | 保存查询文本、一个或多个 `workspaceKey` 和 `topK`；统一去除首尾空白、稳定去重知识库并限制输入容量 |
| `RagTextSearchHit` | 保存连续 rank、当前召回器的 score、chunk/document/section/offset/token、原始 Markdown、内容哈希、标题路径和全部来源；BM25 与向量召回复用同一 chunk 契约 |
| `RagTextSearchResult` | 保存本次实际使用的不可变索引版本、规范请求、按分数排序的命中列表和总耗时 |

请求限制为查询文本 1–4,096 个字符、1–100 个知识库键、`topK` 1–100。重复知识库键按首次出现稳定去重。这里的 `workspaceKeys` 是调用方明确选择的检索范围，使多知识库查询不会默认扫描所有数据；它不是身份认证或 ACL，不能据此声称权限已实现。

Task 10 没有新增 query-parser 依赖。`QueryBuilder` 来自现有 `lucene-core`，会把普通自然语言交给 SmartCN；标点不会被当成 `AND`、字段名或通配符等查询语法。多个分析词以 SHOULD 参与 BM25，命中越多且词越稀有通常得分越高。`TermInSetQuery(workspace_key, ...)` 作为 FILTER，只决定候选是否属于指定知识库，不改变 BM25 分数。

### 4.13 Task 11 的向量检索对象

Task 11 沿用 `RagTextSearchRequest` 和 `RagTextSearchHit`，新增对象和方法仍按职责分开放置：

| 对象 | 职责 |
| --- | --- |
| `RagVectorRetriever` | 固定 current 快照，核对查询客户端模型，调用一次 QUERY Embedding，再执行带 workspace filter 的 `KnnFloatVectorQuery` |
| `RagLuceneRetrievalSupport` | 只放 BM25 与向量共用的 current/manifest/文档数校验、workspace filter 和存储字段恢复方法；不生成查询向量，也不决定召回算法 |
| `RagRetrievalIndexSnapshot` | 保存已经解析并相互匹配的绝对版本目录和 manifest；实体只校验目录名等于 version ID |
| `RagVectorSearchResult` | 保存实际索引版本、规范请求、查询模型、query token 数、Embedding 耗时、向量命中和总耗时 |

`RagEmbeddingClient.model()` 的 provider、模型名和维数必须与 manifest 的 `model` 完全一致，模型请求返回的 `RagEmbeddingResult.model()` 还会再核对一次。这样本地 `bge-m3` 和未来线上 adapter 都遵守同一约束：只要向量空间发生变化，就重建完整索引，不能让“同为 1024 维”掩盖模型不同。向量查询不设置经验相似度阈值，因为首版需要先保留完整 topK 供后续离线评测和 RRF；Lucene cosine score 与 BM25 score 的数值尺度也不能直接比较或相加。

### 4.14 Task 12 的混合检索对象

Task 12 不改变两路 Lucene 查询，而是在它们上方增加纯 Java 编排与结果对象：

| 对象 | 职责 |
| --- | --- |
| `RagHybridRetriever` | 只解析一次 current 快照，按显式候选深度执行 BM25 与向量召回，按 chunk ID 合并并计算 RRF |
| `RagHybridSearchOptions` | 保存 BM25 候选数、向量候选数和 `rrfK`；默认分别为 100、100、60 |
| `RagRetrievedChunk` | 保存与路线分数无关的 chunk 正文、位置、标题路径和完整来源，避免把某一路 rank 当作最终 rank |
| `RagHybridSearchHit` | 保存最终 rank、RRF 分数、共享 chunk，以及可空的 BM25/向量原始 rank 和 score |
| `RagHybridSearchResult` | 保存索引版本、请求、参数、查询模型/token/Embedding 耗时、两路候选数与耗时、最终 hits 和总耗时 |

候选深度必须为 1–100 且不小于最终 `topK`。RRF 对每条存在的路线计算 `1 / (rrfK + routeRank)` 后求和；只命中一路的 chunk 仍是合法候选。最终排序依次使用 RRF 降序、贡献路线数降序、最好路线 rank 升序、chunk ID 升序。原始 BM25 和 cosine score 只保留给排障与评测，不参与融合，避免两个异构量纲被错误相加。

### 4.15 Task 13 的评测对象

Task 13 把“检索代码能运行”和“真实问题能找到正确文档”分开。它没有自动判断某个参数最好，而是提供可重复的离线测量链路：

| 对象 | 职责 |
| --- | --- |
| `RagEvaluationDatasetReader` | 严格按 UTF-8 读取 JSONL；限制 5 MiB、1,000 题，拒绝符号链接、重复 case ID、坏 JSON 和不一致标注 |
| `RagEvaluationCase` / `RagEvaluationTarget` | 保存问题、检索 workspace 和期望来源；目标用稳定的 `workspaceKey + dentryUuid`，需要段落级判断时再加 `chunkId` |
| `RagHybridRetrievalTrace` | 保存一次 `searchWithTrace` 得到的完整 BM25 候选、向量候选和最终 RRF 结果，并校验三路版本、问题和 workspace 一致 |
| `RagEvaluationMetricsCalculator` | 对每条路线匹配 hit 的全部来源，生成逐题目标首次 rank，再按问题宏平均计算 HitRate、Recall 和 MRR |
| `RagRetrievalEvaluator` | 按标注顺序逐题执行；默认 cutoff 为 1/3/5/10；任何题失败或题间 `CURRENT` 改变都终止整份报告 |
| `RagEvaluationReport` | 保存唯一 index version、实际参数、逐题诊断、三路汇总和总耗时；当前只返回 Java 对象，不写文件 |

HitRate@K 表示“前 K 条至少出现一个相关目标的问题比例”；Recall@K 先计算每道题“命中的目标数 / 标注目标总数”，再对所有问题取平均；MRR@K 取每题第一个相关结果 rank 的倒数，前 K 条没有相关结果则为 0，再做平均。文档去重后一个 chunk 可能有多个来源，所以匹配会检查 `sources` 全列表，不能只看主来源。一个标注若带 `chunkId`，必须同时满足来源和 chunk 两个条件。

### 4.16 Task 14 的全链路构建对象

Task 14 没有把算法塞进一个新 Service，而是增加一个只负责顺序调用已有组件的 pipeline：

| 对象 | 职责 |
| --- | --- |
| `RagIndexBuildPipeline` | 接收 exported 根目录，一次调用串联扫描、规范化、解析、切块、Embedding 和原子发布；每个阶段前后执行完整性检查并记录日志 |
| `RagIndexBuildReport` | 只保存成功构建的路径、来源文档数、主动排除数、真实失败数、各阶段数量、模型、Embedding 批次、发布结果和耗时，不把正文、AST 或全部向量继续挂在返回对象上 |
| `RagIndexBuildTimings` | 分别保存扫描、规范化、解析、切块、Embedding、发布和总耗时，并保证所有时长非负且总耗时覆盖阶段耗时 |

成功报告的数量必须能互相证明：`sourceDocuments = canonicalDocuments + duplicateOccurrences`，每个规范文档都必须至少产生一个 chunk，每个 chunk 恰好对应一个向量，Embedding 成功批数等于尝试批数，最后还要与 manifest 的文档、来源、chunk、向量、模型和 token 数逐项一致。这样调用方拿到报告就代表 `CURRENT` 已经指向一个经过重开校验的完整版本，而不是某个中间阶段成功。

## 5. 代码入口与执行顺序

入口是 `RagSnapshotReader.scan(Path exportedRoot)`。它是 `rag/component` 下的单一具体类，没有对应的 service 接口和 Impl，调用方式：

```java
RagSnapshotReader reader = new RagSnapshotReader(objectMapper);
RagSnapshotScanResult result = reader.scan(Path.of("C:/exports/exported"));
```

一次调用按以下顺序执行：

1. 把输入根目录转成绝对规范路径；根目录为空、不存在、不是目录、不可读或本身是符号链接时，抛出公共 `BusinessException`，错误码为 `RAG_SNAPSHOT_ROOT_INVALID`。
2. 按目录名排序读取每个知识库，不把根目录中的普通文件当作知识库。
3. 使用不跟随符号链接的文件树遍历收集候选文档和 `_export-report.json`；跳过正文之外的 `assets`、`attachments`。
4. 先读取报告，确定 `workspaceName`，分别收集主动排除项和源覆盖失败；旧报告缺少 `excludedDocuments` 时按空列表处理。
5. 按目录深度和相对路径读取文档，使父文档先于引用文档处理。
6. 校验 manifest，检查 Markdown 大小，严格按 UTF-8 解码并计算 SHA-256。
7. 根据物理候选目录建立直接父引用关系；父文档读取失败不会导致可读子引用一起丢失。
8. 最后统一排序并返回结果。

扫描过程不创建文件、不写数据库、不修改 exported，也不会持有遍历流或文件句柄到方法返回之后。

完成扫描后，Task 2 的直接调用方式是：

```java
RagSnapshotScanResult scanResult = reader.scan(Path.of("C:/exports/exported"));
RagCanonicalizationResult result = new RagDocumentCanonicalizer()
        .canonicalize(scanResult.documents());
```

`canonicalize` 按以下顺序执行：

1. 校验输入列表及其中元素非空；空列表返回四项均为空或 0 的结果。
2. 对每篇 Markdown 删除最多一个开头 BOM，再统一换行符；除此之外不修改任何字符。
3. 用 JDK `MessageDigest` 对规范化 UTF-8 字节计算小写 SHA-256。
4. 先按哈希定位候选组，再比较完整规范化字符串；因此即使出现 SHA-256 碰撞，不同全文也不会被错误合并。
5. 把每个原始出现位置转换为 `RagDocumentSource`，相同规范正文下的来源统一排序并移除完全相同的来源记录。
6. 主来源依次优先选择顶层文档、引用深度更浅的文档，再比较 `workspaceKey`、`relativePath`、`dentryUuid` 和其余稳定字段。
7. 规范文档按内容哈希和全文稳定排序，返回计数与不可变结果。

Task 3 的直接调用方式是：

```java
RagSegmentationResult result = new RagMarkdownSegmenter()
        .segment(canonicalResult.documents());
```

`segment` 按以下顺序执行：

1. 校验输入列表，按 `documentId` 和正文稳定排序；空列表返回 0 项统计。
2. 使用 flexmark 0.64.8 和表格扩展把规范化 Markdown 解析为 AST。AST 是按 Markdown 语法组织的树，代码围栏中的 `#` 不会被当作标题。
3. 读取顶层节点，以标题的原始起始位置建立章节边界；标题前有正文时建立空标题路径的前言章节，没有标题时整篇只有一个章节。
4. 用“标题级别 + 标题文本”栈建立 `headingPath`。新标题出现时移除级别大于等于它的旧标题，因此从 `###` 回到 `##` 时不会错误嵌套。
5. 在每个章节内按 AST 顶层节点建立结构块；节点间空白或未分类字符也形成块，保证字符区间连续、不重叠。
6. `rawMarkdown` 始终通过 `normalizedMarkdown.substring(startOffset, endOffset)` 取得，不使用 Markdown 渲染器重建文本。
7. 汇总章节和块数量，返回不可变结果。Task 3 不根据尺寸合并或拆开结构块。

Task 4 的统一接口调用方式是：

```java
RagEmbeddingResult result = ragEmbeddingClient.embed(
        List.of("如何重置密码？"),
        RagEmbeddingInputType.QUERY
);
```

启用本地 Ollama 时，可通过环境变量或独立环境配置提供下面这些属性；Task 4 没有把示例写入项目的 `application.yml`：

```yaml
rag:
  embedding:
    enabled: true
    provider: OLLAMA
    base-url: http://127.0.0.1:11434
    model: bge-m3
    expected-dimensions: 1024
    batch-size: 8
    connect-timeout-seconds: 5
    request-timeout-seconds: 120
    truncate: false
```

未配置时 `RagEmbeddingProperties` 使用同样的默认值，但 `enabled=false`。Spring 启用后，`RagEmbeddingConfiguration` 根据 provider 创建 `RagEmbeddingClient`；当前只有 `OLLAMA` 分支会创建 `OllamaEmbeddingClient`。一次本地调用的执行顺序是：

1. 构造客户端时校验 provider、模型名、维数、批量大小、超时、`truncate` 和 `baseUrl`。地址只能是没有账号、查询、片段和额外路径的 HTTP(S) origin。
2. `embed` 校验输入列表、每条非空文本、批量上限和输入用途；不合法输入不会请求模型。
3. 请求体按输入顺序发送 `model`、`input` 和固定为 `false` 的 `truncate`；JDK `HttpClient` 不跟随重定向，并分别应用连接和请求超时。
4. 最多读取 16 MiB 响应；非 2xx、网络中断和超时归为模型请求失败，HTTP 错误正文不会进入业务异常。
5. 解析 `embeddings` 和 `prompt_eval_count`，逐个校验向量数量、维数、数值类型和有限性，再组装不可变结果。

以后接线上模型时，应新增另一个 `RagEmbeddingClient` 适配器，并在 `RagEmbeddingConfiguration` 增加对应选择分支。切块、索引和查询调用方不应包含 Ollama URL 或线上鉴权逻辑。`apiKey` 属性已经预留且不会出现在 Lombok `toString` 中，但当前 Ollama 适配器不读取它，不能把“存在字段”理解为线上 provider 已经可用。

Task 5 的直接调用方式是：

```java
RagTokenCount result = ragTokenCounter.count(
        "如何重置忘记的用户密码？",
        RagEmbeddingInputType.DOCUMENT
);
```

如需 Spring 装配，可在独立环境配置中提供以下属性；Task 5 没有修改项目现有 `application.yml`：

```yaml
rag:
  tokenization:
    enabled: true
    model: bge-m3
    tokenizer-path: .rag-models/bge-m3/tokenizer.json
    expected-sha256: 21106b6d7dab2952c1d496fb21d5dc9db75c28ed361a05f5020bbba27810dd08
    max-context-tokens: 8192
```

一次计数按以下顺序执行：

1. 首次构造时校验模型只能是 `bge-m3`、上下文为正数、路径是非符号链接普通文件且大小在 1 到 64 MiB 之间。
2. 流式计算文件 SHA-256；摘要不符立即以 `RAG_TOKENIZATION_CONFIGURATION_INVALID` 失败，不让错误 tokenizer 改变后续切块边界。
3. 在仅覆盖加载动作的锁内临时设置 DJL `OPT_OUT_TRACKING=true`，阻止第三方库探测 AWS 遥测；加载后恢复原系统属性。运行时不从 Hugging Face 下载任何文件。
4. DJL 从本地 JSON 创建 tokenizer，并显式关闭 truncation；后续调用在 Java 对象锁内串行访问原生资源，避免并发和关闭互相踩踏。
5. `count` 拒绝空白文本和空用途，编码时加入模型特殊 token，返回完整计数。计数超过 8192 也如实返回，并由 `exceedsContext()` 标记，而不是截断或执行 Embedding。
6. `close()` 幂等释放原生资源；关闭后的调用以 `RAG_TOKENIZATION_FAILED` 明确失败。

Task 6 的直接调用方式是：

```java
RagChunkingResult result = new RagTextChunker(
        ragTokenCounter,
        RagChunkingOptions.defaults()
).chunk(segmentationResult);
```

`chunk` 按以下顺序执行：

1. 逐文档、逐章节处理，不把不同标题路径的正文合并在同一个 chunk 中。
2. 把空白块附到它后面的非空结构块，形成可追踪的完整单元；纯尾随空白不单独生成无意义向量。
3. 把文档名或章节 `headingPath` 变成标题上下文，并在每次候选组合时用官方 tokenizer 计算“标题 + 原始 Markdown”的真实 token 数。
4. 在达到 512 token 后优先结束当前组；若加入下一个完整块会超过 768，也先结束当前组。表格、代码、列表和段落都不从内部截断。
5. 后续组从前一组尾部选择尽可能多的完整单元作为 overlap，但 overlap 自身最多 96 token，加入后整个 chunk 仍不能超过 768。overlap 不跨章节，也不跨过一个超长块。
6. 单个非空结构块连同标题超过 768 时不生成超限 chunk，而是进入 `RagOversizedBlock`。普通非空 block 必须进入 chunk 或这个诊断，两者之外没有静默丢失路径。
7. chunk ID 根据文档、章节、顺序与 block ID 计算 SHA-256；相同输入和配置会得到稳定顺序与稳定 ID。
8. Task 7 在第 6 步检测到超长块时按类型分派：表格重复表头并按完整行装箱；代码先按空行组装箱，失败后按完整行；列表按顶层项装箱。每个候选仍重新精确计数且不能超过 768。
9. 若一个完整表格数据行仍超限，Task 8 补充才进入单元格 fallback：先解析真实列边界，选择“同行其余列加表头可以放入限制”的最长单元格，再按句号、分号、问号、感叹号或空白边界贪心取最长片段。扫描状态保证边界不落入 HTML 标签或未闭合 HTML、反引号代码、Markdown 链接标签/目标、转义字符；链接目标和转义的 `|` 也不被误认成列边界。
10. 拆出的每个片段单独形成 chunk，并把原 block ID、片段顺序、策略和真实 offset 写入 `blockFragments`。重复表头、同行短列或代码围栏只保存在 `embeddingPrefix/embeddingSuffix`，不会污染 `rawMarkdown` 或引用区间；多个片段的 `rawMarkdown` 连续拼接仍严格等于原块。
11. 若重复结构上下文本身、代码行、顶层列表项或表格单元格在没有安全边界时仍超限，原块继续进入 `RagOversizedBlock`，同时在 `splitFailures` 中记录 `STRUCTURAL_CONTEXT_EXCEEDS_LIMIT` 或 `ATOMIC_PART_EXCEEDS_LIMIT`；不会固定字符硬切或破坏 Markdown/HTML 标记。

Task 8 的直接调用方式是：

```java
RagChunkEmbeddingResult result = new RagChunkEmbeddingProcessor(ragEmbeddingClient)
        .embed(chunkingResult);
```

一次批量编排按以下顺序执行：

1. 读取客户端当前 `model()` 和 `maxBatchSize()`；模型为空或容量非正数时在调用 provider 前拒绝执行。
2. 检查全部 chunk ID 唯一，防止后续索引无法确定一个向量属于哪一个 chunk。
3. 按 `RagChunkingResult.chunks()` 的稳定顺序分批，每批只发送 `RagTextChunk.embeddingText`，用途固定为 `DOCUMENT`；原文、来源和 offset 不进入模型请求。
4. 每个 provider 结果先验证模型、用途、输入数、向量数、连续序号和维数。整批完全合法后，才把它转换为带全局输入序号的 `RagChunkEmbedding` 并累加 token。
5. 第一个批次抛出运行异常或返回无效结果后立即停止，不调用后续批次。成功前缀和 token 合计不包含失败批次；公共 `BusinessException` 原样保留错误码，其他运行异常记为 `INTERNAL_ERROR`。
6. 无论成功还是失败，Task 7 留下的 `oversizedBlocks` 和 `splitFailures` 都原样进入汇总结果。它们不是 Embedding 请求输入，也不能因为合法 chunk 已生成向量就被当成“全语料完成”。

Task 9 的直接调用方式是：

```java
RagIndexPublication publication = ragLuceneIndexPublisher.publish(
        chunkingResult,
        embeddingResult,
        canonicalResult.documents()
);
Path currentIndex = ragLuceneIndexPublisher.currentIndexDirectory();
```

一次发布按以下顺序执行：

1. 在任何目录写入前检查 `chunkingResult`、`embeddingResult` 和规范文档列表。Embedding 必须 `completed=true`，不能带失败批次；切块结果和 Embedding 汇总都必须是零 oversized、零 split failure。
2. 核对 chunk 数、向量数、`inputChunks`、每个全局序号、chunk ID、ID 唯一性、模型维数和规范文档来源。任一点不匹配都抛 `RAG_INDEX_INPUT_INVALID`，不会创建索引根目录。
3. 同一个 JVM 对规范化根路径加 `ReentrantLock`，再对根目录 `.publish.lock` 获取操作系统文件锁。这样同一进程和多个本机进程不会同时切换同一个索引。
4. 生成 `idx_<UTC毫秒时间>_<输入摘要>` 版本 ID，在根目录 `.staging/` 下创建唯一临时目录。使用 SmartCN `IndexWriter` 按稳定 chunk 顺序写入文本、向量和来源字段。
5. 写入 `manifest.json`，关闭 writer 后重新用 `DirectoryReader` 打开 staging；核对 Lucene document 数、所有叶段向量数量、`FLOAT32`、字节长度和模型维数。不能重开或数量不一致时归为 `RAG_INDEX_BUILD_FAILED`。
6. 只在完整校验成功后，使用 `ATOMIC_MOVE` 把 staging 目录移动到 `versions/<versionId>`。文件系统不支持原子目录移动时以 `RAG_INDEX_PUBLISH_FAILED` 拒绝发布，不退化为普通移动。
7. 将版本 ID 写入根目录临时指针文件并强制刷新，再用 `ATOMIC_MOVE + REPLACE_EXISTING` 替换 `CURRENT`。读者因此只会看到旧完整版本或新完整版本，不会看到 staging。
8. 成功后返回版本目录和指针；旧 `versions/idx_*` 不删除。失败时尽力清理 staging，原 `CURRENT` 保持不变。若版本目录已经原子发布、但替换 `CURRENT` 失败，会留下一个未被指针引用的完整孤立版本；它不是半成品，当前 Task 不自动清理。

实际目录是目录树，不是单个索引文件：

```text
<root-directory>/
  CURRENT                         # 一行版本 ID
  .publish.lock                   # 发布互斥锁
  .staging/                       # 构建中的临时版本；成功后移走
  versions/
    idx_20260813095122673_abcd.../
      segments_*                  # Lucene 自己管理的多个索引文件
      _*.cfs / _*.si / ...
      manifest.json
```

调用方不能猜最新目录名，应读取发布器的 `currentIndexDirectory()`；它会验证 `CURRENT` 格式、目录边界、存在性和符号链接安全。Task 9 本身仍只负责发布，Task 14 通过下面的直接方法完成上游调用编排：

```java
RagIndexBuildPipeline pipeline = new RagIndexBuildPipeline(
        objectMapper,
        ragTokenCounter,
        ragEmbeddingClient,
        ragLuceneIndexPublisher
);
RagIndexBuildReport report = pipeline.build(
        Path.of("C:/exports/exported")
);
```

一次 `build` 按以下顺序执行：

1. 规范化输入路径并调用 `RagSnapshotReader`。零文档、任何 `_export-report.json` 真实覆盖失败或任何扫描 issue 都以 `RAG_INDEX_PIPELINE_INCOMPLETE` 停止；可信 `sourceExclusions` 可以非空并进入成功报告，此时仍不会成为待切块文档。若被阻断，尚未调用 tokenizer、Embedding 或发布器。
2. 将所有可读出现位置规范化和精确去重；结果必须至少有一篇规范文档。
3. 无损解析所有规范文档，再按现有 512/768/96 规则切块。每篇规范文档都必须至少产生一个 chunk，并且 oversized 与 split failure 都必须为 0。
4. 用注入的 `RagEmbeddingClient` 顺序批处理全部 chunk。`completed`、失败批次、向量数和 chunk 数必须完全一致；失败消息保留原模型错误码和批次位置。
5. 只有前四步全部完整才调用 `RagLuceneIndexPublisher.publish`。发布器再次核对输入、重开 Lucene 后原子替换 `CURRENT`。
6. 返回成功报告，记录各阶段数量、模型、批次、路径和耗时。底层 `BusinessException` 保持原错误码；纯 Java 意外错误才包装为 `RAG_INDEX_PIPELINE_FAILED` 并标明 `SNAPSHOT_SCAN`、`CANONICALIZATION`、`SEGMENTATION`、`CHUNKING`、`EMBEDDING` 或 `PUBLICATION` 阶段。

pipeline 不自动监听 exported，也不建立定时任务。exported 路径是 `build(Path)` 的显式参数，Lucene 根目录继续由 `RagIndexProperties`/`rag.index.root-directory` 提供，因此代码没有写死开发机路径。调用方可以在后续调度器、命令入口或 Controller 中复用同一方法，但这些触发方式不属于 Task 14。

Task 10 的直接调用方式是：

```java
RagBm25Retriever retriever = new RagBm25Retriever(
        ragLuceneIndexPublisher,
        objectMapper
);
RagTextSearchResult result = retriever.search(
        new RagTextSearchRequest(
                "白盒测试",
                List.of("软件部_AI应用"),
                10
        )
);
```

一次 BM25 查询按以下顺序执行：

1. `RagTextSearchRequest` 去除查询与知识库键的首尾空白、稳定去重 workspace，并在访问磁盘前拒绝空查询、空 workspace、超长输入和非法 `topK`。
2. `RagBm25Retriever` 调用发布器的 `currentIndexDirectory()`。没有 `CURRENT` 返回 `RAG_RETRIEVAL_INDEX_UNAVAILABLE`；指针格式、目标目录或安全检查失败转换为 `RAG_RETRIEVAL_INDEX_INVALID`。
3. 只读取 current 版本目录内非符号链接的 `manifest.json`，反序列化后核对 manifest 的 `versionId` 必须等于目录名。
4. 打开 `FSDirectory` 与 `DirectoryReader`，核对 reader 文档数等于 manifest 的 chunk 数。本次方法返回前 reader 始终保持打开，因此 `CURRENT` 同时切换不会让同一次查询跨两个版本。
5. 使用 `SmartChineseAnalyzer` 和 `QueryBuilder` 分析普通自然语言；如果输入只有标点、分析后没有词项，直接返回同一版本的空结果。
6. 文本查询作为 MUST，`workspace_key` 的 `TermInSetQuery` 作为 FILTER，`IndexSearcher` 显式使用 `BM25Similarity` 并只取 `topK`。
7. 按 Lucene score 顺序读取存储字段；Jackson 恢复标题路径、主来源和全部来源，数值字段恢复 chunk/section/offset/token。缺字段、坏 JSON 或来源契约不一致视为索引无效，不返回半条命中。
8. 返回结果后 analyzer、reader 和 directory 自动关闭。下一次调用重新读取 `CURRENT`，所以 Task 9 发布新版本后无需重启检索器。

Task 11 的直接调用方式是：

```java
RagVectorRetriever retriever = new RagVectorRetriever(
        ragEmbeddingClient,
        ragLuceneIndexPublisher,
        objectMapper
);
RagVectorSearchResult result = retriever.search(
        new RagTextSearchRequest(
                "数据库故障以后怎样从备份恢复？",
                List.of("软件部_AI应用"),
                10
        )
);
```

一次向量查询按以下顺序执行：

1. 复用 Task 10 的请求对象，在访问索引或模型前拒绝空查询、空 workspace、超限数量和非法 `topK`。
2. `RagLuceneRetrievalSupport` 读取一次 `CURRENT` 和 manifest，创建 `RagRetrievalIndexSnapshot`。后续步骤一直使用该版本目录，即使发布器同时切换 current，本次请求也不会漂移到新版本。
3. 在调用模型前比较 `RagEmbeddingClient.model()` 和 manifest；provider、模型名或维数任一不同即返回 `RAG_RETRIEVAL_MODEL_MISMATCH`，避免先支付一次无效推理成本。
4. 把规范查询文本作为单元素列表传给 `embed(..., QUERY)`。结果必须恰好包含一个 QUERY 向量；响应模型再次与 manifest 核对。客户端已有的配置、请求和响应错误码原样传播。
5. 打开 snapshot 的 `FSDirectory` 与 `DirectoryReader`，核对文档数、每个叶段向量维数和全索引向量总数与 manifest 一致。
6. 用查询向量、`topK` 和 `TermInSetQuery(workspace_key, ...)` 创建 `KnnFloatVectorQuery`。过滤发生在 Lucene KNN 内部，不会先搜索全部知识库再在 Java 中丢弃越界结果。
7. 复用公共 support 恢复与 BM25 相同的完整 chunk 元数据。去重文档只要任一来源属于指定 workspace 就能命中，所以主来源可能属于另一个知识库，调用方应查看 `sources` 判断覆盖范围。
8. 返回 `RagVectorSearchResult`，其中分别保存模型报告的 query token/Embedding duration 和包含 current 解析、模型调用、reader、KNN、元数据恢复的总 duration；随后关闭 reader 和 directory。

Task 12 的直接调用方式是：

```java
RagHybridRetriever retriever = new RagHybridRetriever(
        ragEmbeddingClient,
        ragLuceneIndexPublisher,
        objectMapper
);
RagHybridSearchResult result = retriever.search(
        new RagTextSearchRequest(
                "数据库故障以后怎样从备份恢复？",
                List.of("软件部_AI应用"),
                10
        ),
        new RagHybridSearchOptions(100, 100, 60)
);
```

混合查询先规范输入并解析一次 `CURRENT`，随后构造两个只改变候选 `topK` 的内部请求。BM25 和向量 retriever 都通过包内重载读取同一个 `RagRetrievalIndexSnapshot`；即使 QUERY Embedding 期间发布器切换 current，本次两路仍读取开始时的旧不可变版本。两路都成功后才按 chunk ID 合并；同一 chunk 的两份存储元数据必须完全一致，否则索引视为损坏。纯标点导致 BM25 没有分析词项属于成功的空路线，向量候选仍可返回；模型、索引或任一路真正失败时整次调用失败，不静默降级成单路。

当前 BM25、向量和混合查询都会按调用打开 reader。混合查询顺序执行 BM25 和向量路线，逻辑清楚且没有引入线程池；在当前每库 300–1,000 篇短文档、每路最多 100 个候选的规模下，融合本身只处理最多 200 个唯一 chunk。未来有 Controller 和明确并发 SLA 后，再单独评估 reader 缓存、并行路线、查询缓存或失败降级，不能提前把这些策略混进 RRF 正确性。

Task 13 的直接调用方式是：

```java
List<RagEvaluationCase> cases = new RagEvaluationDatasetReader(objectMapper)
        .read(Path.of("C:/rag-evaluation/retrieval-cases.jsonl"));

RagEvaluationReport report = new RagRetrievalEvaluator(
        new RagHybridRetriever(ragEmbeddingClient, ragLuceneIndexPublisher, objectMapper)
).evaluate(cases, RagEvaluationOptions.defaults());
```

一行 JSONL 的最小格式如下。`dentryUuid` 来自 exported 文档的 `manifest.json`，不是规范正文 hash；这样正文更新后仍能复用问题标注意图，但索引重建后必须重新运行报告。

```json
{"caseId":"database-001","queryText":"数据库损坏后怎样使用备份恢复？","workspaceKeys":["软件部_AI应用"],"expectedTargets":[{"workspaceKey":"软件部_AI应用","dentryUuid":"目标文档UUID"}]}
```

评测器为每题创建 `topK=最大 cutoff` 的最终请求，同时保留 options 中更深的 BM25/vector 候选。`searchWithTrace` 只解析一次 `CURRENT`，顺序执行一次 BM25 和一次 Query Embedding + KNN，再从这两份候选产生 RRF；因此比较三路不会让本地 `bge-m3` 对同一道题重复推理。每题结束时转为统一的 route 诊断；所有题完成且 version ID 完全相同后才计算汇总。当前按题 fail-fast，不返回“前几题成功”的部分指标，避免残缺数据看起来像完整基线。

## 6. 失败边界与容量

整次扫描必须失败的情况只有输入边界无法信任或无法开始遍历，例如根目录无效、无法列出知识库，或者发现超过 100,000 个候选文档出现位置。它们统一使用 `common.exception.BusinessException`，分别携带 `RAG_SNAPSHOT_ROOT_INVALID`、`RAG_SNAPSHOT_SCAN_FAILED` 或 `RAG_SNAPSHOT_LIMIT_EXCEEDED`。单个目录项不可读、单篇内容损坏、单份 report 损坏和符号链接属于局部问题，记录 RAG 自己的 issue 后继续。

“扫描器继续返回可读文档”和“允许发布完整索引”是两个不同边界。扫描器保留局部成功，方便排障和人工查看；pipeline 则必须保证完整发布，因此增加三类公共错误：

- `RAG_INDEX_PIPELINE_INPUT_INVALID`：`build` 的 exported 根路径为 null，在任何文件访问前拒绝。
- `RAG_INDEX_PIPELINE_INCOMPLETE`：源覆盖失败、扫描 issue、零文档、某篇文档没有 chunk、切块诊断或 Embedding 部分失败。它表示输入链路不完整，不会调用 Lucene 发布器。
- `RAG_INDEX_PIPELINE_FAILED`：某个阶段发生未预期的普通运行异常，消息带阶段名；已有的快照、tokenizer、Embedding 和索引 `BusinessException` 不会被改写。

当前 pipeline 是同步、全量、fail-fast 方法，没有阶段重试、断点恢复、取消或跨调用进度持久化。多个构建同时到达时可能各自执行昂贵的扫描和 Embedding，最终发布阶段仍由 Task 9 的进程锁和文件锁串行化；生产出现明确并发触发需求后，应在调用入口增加任务互斥，而不是削弱发布器的原子检查。

Embedding 的失败分为三层，便于后续准确定位：

- `RAG_EMBEDDING_CONFIGURATION_INVALID`：provider 尚未实现，或 URL、模型、维数、批量、超时和截断策略不合法；通常在 Bean 创建或客户端构造时发现。
- `RAG_EMBEDDING_REQUEST_FAILED`：Ollama 未启动、连接/请求超时、中断、非 2xx，或请求发送/序列化失败；这说明没有拿到可用模型结果。
- `RAG_EMBEDDING_RESPONSE_INVALID`：服务返回了 2xx，但 JSON、向量数量、维数、数值或 token 统计不符合契约；这通常表示模型配置不匹配或 provider 协议变化。

Token 计数有两层失败：

- `RAG_TOKENIZATION_CONFIGURATION_INVALID`：模型、上下文、路径、文件大小、SHA-256 或 tokenizer 内容不合法；通常在显式启用 Bean 或直接构造计数器时发现。
- `RAG_TOKENIZATION_FAILED`：已加载资源在编码或关闭时失败，或者关闭后仍被调用；空白文本和空用途属于调用参数错误，不包装成业务配置错误。

索引发布有四层失败：

- `RAG_INDEX_CONFIGURATION_INVALID`：索引根目录缺失、受管路径越界或关键路径是符号链接；先修部署路径，不应通过关闭检查绕过。
- `RAG_INDEX_INPUT_INVALID`：Embedding 不完整、仍有上游诊断，或 chunk/向量/来源的数量、ID、顺序和维数不一致；必须回到切块或 Embedding 修复整批输入。
- `RAG_INDEX_BUILD_FAILED`：Lucene 写入、manifest 序列化或重开验证失败；staging 不会成为 current。
- `RAG_INDEX_PUBLISH_FAILED`：版本已存在、文件锁/指针读取失败、文件系统不支持原子移动或 `CURRENT` 不安全；旧 current 仍是唯一有效版本。

文本、向量和混合召回复用四层基础失败：

- `RAG_RETRIEVAL_INPUT_INVALID`：请求为空、查询为空或超过 4,096 字符、workspace 范围为空/超限/含空值、`topK` 不在 1–100，或混合候选深度/`rrfK` 非法。
- `RAG_RETRIEVAL_INDEX_UNAVAILABLE`：索引功能尚未发布任何 `CURRENT`。这是明确的未就绪状态，不回退扫描 exported。
- `RAG_RETRIEVAL_INDEX_INVALID`：current 指针、版本目录、manifest、文档计数或存储元数据损坏。返回该错误而不是跳过坏 hit，避免不完整结果看起来成功。
- `RAG_RETRIEVAL_FAILED`：索引边界合法，但查询构造或运行发生未预期运行错误。当前没有自动重试，调用方应保留错误码和安全消息定位。

向量和混合召回额外使用 `RAG_RETRIEVAL_MODEL_MISMATCH` 表示查询客户端声明或返回的 provider、模型名、维数与索引 manifest 不一致。模型连接、超时和协议错误不改写为泛化检索错误，而是继续使用 `RAG_EMBEDDING_CONFIGURATION_INVALID`、`RAG_EMBEDDING_REQUEST_FAILED` 或 `RAG_EMBEDDING_RESPONSE_INVALID`，这样可以直接判断应该检查索引、模型配置、Ollama 进程还是 provider 响应。混合检索当前要求两路都成功；“一路错误时退化到另一路”是尚未设计的可用性策略，不属于 RRF 算法本身。

评测再增加三层公共错误：

- `RAG_EVALUATION_INPUT_INVALID`：直接方法收到空问题集、超过 1,000 题、null 项、重复 case ID 或空 options；此时不会访问索引或模型。
- `RAG_EVALUATION_DATASET_INVALID`：JSONL 路径不是安全可读普通文件、超过 5 MiB、不是严格 UTF-8、某行 JSON/字段约束无效、case ID 重复或没有有效题目；消息保留行号便于修正。
- `RAG_EVALUATION_FAILED`：某一题的检索、模型、索引或指标转换失败，或者题与题之间 current 发生切换；消息保存 case ID 和原始 RAG 错误码。整份报告失败，不对部分问题计算指标。

当前限制是每篇 `README.md` 最大 2 MiB、每次最多 100,000 个出现位置。首版每次执行全量扫描、全量内存规范化和 AST 结构解析，没有文件时间戳缓存、数据库增量状态或流式分批处理。结构结果会同时引用规范文档并保存章节/块原文，峰值内存随正文和 AST 节点数量增长。用户当前每个知识库约 300 到 1,000 篇文档，真实 378 篇规范文档已验证；若未来规模明显增长，再根据生产内存基线设计分批或增量处理。

本机 `bge-m3` 是约 566.70M 参数的 BERT Embedding 模型，Ollama 中为 F16、约 1.2 GiB，模型上下文为 8192 token，输出固定为 1024 维。Task 4 每次最多接收配置的 8 条文本，但它不负责把长文切到 8192 token 以内，也不自动拆成多批。未来更换模型或 provider 时，只要模型名称、向量算法或维数变化，就必须重建全部向量索引；不同模型生成的向量不能混在同一索引中比较。

Task 8 根据客户端声明的批量上限自动拆批，当前默认 batchSize=8。补充加固后的真实 3,667 个 chunk 会形成 `ceil(3667 / 8) = 459` 批，其中前 458 批各 8 条、最后一批 3 条。当前默认顺序执行，没有并发、重试、取消、恢复或持久化进度；失败会返回完成前缀，但调用方不得把 `completed=false` 的结果发布为完整索引。这个设计优先保证小规模本地模型的可调试性，未来线上 provider 仍可通过自己的 `maxBatchSize()` 使用同一编排器。

本机约 14 GiB 可见内存下，同时运行约 3.1 GiB 的 IDEA、Ollama 模型 runner 和 Maven 测试 JVM 曾触发 Windows “分页文件太小”及 JVM 原生内存分配失败。关闭 IDEA 后真实模型 smoke 和完整回归通过。这个现象属于本机资源限制，不是编排逻辑失败；人工测试时应关闭高占用程序或增大 Windows 分页文件，并给 Maven 使用受限堆。

Task 5 的官方 `tokenizer.json` 为 17,098,108 字节，固定 SHA-256 为 `21106b6d7dab2952c1d496fb21d5dc9db75c28ed361a05f5020bbba27810dd08`。它不会提交到 Git，也不会被应用自动下载；新环境需要由部署步骤单独获取并核验。计数器用 `synchronized` 保护原生句柄，正确性优先于并行吞吐；当前每库 300–1000 篇短文档可先顺序计数，最终链路明确后再用真实语料建立性能基线。

Task 6/7 会为候选组合反复调用 tokenizer，以正确性和可调试性优先。Task 7 验收时，真实 378 篇规范文档生成 3,663 个 chunk，并留下 1 个约 1,500-token 的超长表格数据行。Task 8 补充把该行安全拆为 4 个 `TABLE_CELL_SAFE_BOUNDARIES` 片段；当前共 3,667 个 chunk，P50=136、P95=582、最大 768 token，137 个结构片段的策略为表格行 75、表格单元格 4、代码 52、列表 6，真实语料的 oversized 与 split failure 均为 0。新语料若缺少安全边界或标记不完整，仍会明确失败，不会硬切。

Task 9 首版每次全量重建：不修改 current 版本，不在旧索引上逐条 update，也不清理历史版本。真实 3,667 个 chunk、3,667 个 1024 维向量在本机临时目录最后一次约 3.53 秒完成 Lucene 构建、重开验证和发布；这次测试使用确定性假向量隔离索引成本，不代表 Ollama 生成全量向量的耗时，也不是生产磁盘 SLA。Lucene 在未启用 `jdk.incubator.vector` 时仍正确工作，只会提示向量运算可进一步优化；是否加入 JVM 参数应在部署性能基线后决定。

Task 10 真实语料对“白盒测试”的 top 10 查询约 98 ms，包含打开 reader、验证 manifest、执行 BM25、读取与反序列化命中元数据的完整方法耗时。该数字来自本机临时索引的一次运行，不是并发或生产 SLA；没有测 QPS、P95/P99、多个调用线程、冷磁盘和杀毒软件影响。BM25 只依赖词项共同出现，同义词或语义相关但没有相同词的内容可能漏召回，这正是后续向量召回的职责，不应通过偷偷改变 Task 10 分数来掩盖。

Task 11 的 3,667-chunk 容量 smoke 用确定性假向量隔离 KNN/过滤/元数据成本，目标向量精确命中第一、score 1.0000，完整方法约 168 ms；它不代表真实语义质量。本机 Ollama 三文档 smoke 使用真实 `bge-m3`，数据库恢复问题把恢复文档排第一、score 0.8746，13 个 query token 的 Embedding 约 130 ms、总计约 213 ms。两者都是单次本机观测，不是生产 SLA；尚未测试全量真实向量的检索效果、并发 QPS、P95/P99 或模型不可用时的降级。

Task 13 默认最多读取 1,000 题，但它是顺序离线工具，不是在线并发接口。每题会打开两次 Lucene reader（BM25 和 KNN）并执行一次 Query Embedding；本地模型总耗时会近似随题数线性增长。首轮建议人工审核 20–50 题，确保标签可信后再扩大。仓库中的三条中文 JSONL 只是无敏感内容的格式与自动测试夹具，不能作为当前知识库的真实质量结论；nDCG 需要分级相关性标签，当前二元相关标注阶段暂不实现。

Task 14 对当前真实 exported 的首次运行在扫描后发现 459 个可读出现位置和 20 条源覆盖失败，因此按设计在 Embedding 前返回 `RAG_INDEX_PIPELINE_INCOMPLETE`。Task 15 核对出其中 19 条为 `.able/.dlink/.amind` 的明确范围排除，1 条 `.xlsx` 为真实失败，但磁盘报告仍是旧格式，所以当前只读结果仍为 0 条排除和 20 条失败。必须先用新版重新同步，使报告预计变为 19 条排除；`.xlsx` 成功后真实覆盖失败才能归零，再测完整构建时间、峰值内存和最终索引大小。

## 7. 自动化与人工验证

单元测试 `RagSnapshotReaderTests` 覆盖：

- 多知识库读取、稳定排序和相同内容不去重。
- 一级、二级引用的直接父 UUID 与深度。
- manifest warnings、SHA-256 和绝对源目录。
- 主动排除报告与真实失败报告分别转换，旧报告没有排除字段时兼容为空。
- 不完整文档、坏 manifest、超大 Markdown 的失败隔离。
- 父文档损坏时仍保留可读引用。
- 跳过 `assets` 与 `attachments`。
- 无效根目录整次失败。

`RagSnapshotRealCorpusSmokeTests` 默认跳过，传入 `rag.snapshot.root` 才读取真实快照。2026-08-14 对 `C:\Users\Administrator\Desktop\output\exported` 的只读结果为：459 个文档出现位置、0 条主动排除、20 条源覆盖失败、0 条扫描 issue。0/20 是旧报告契约的真实读数，不代表新版分类没有生效。

`RagDocumentCanonicalizerTests` 的 13 个测试覆盖：空输入；BOM 与三种换行；Markdown 结构和尾随空格原样保留；相同或不同 UUID 的精确内容合并；相似内容不合并；主来源排序；输入顺序不影响结果；来源去重；集合不可修改；空输入元素拒绝。`RagCanonicalizationRealCorpusSmokeTests` 使用同一个 `rag.snapshot.root`，2026-08-12 的真实结果为 459 个输入出现位置、378 个规范文档、81 个重复出现位置、459 个保留来源。

`RagMarkdownSegmenterTests` 的 10 个测试覆盖：标题前正文；ATX 和 Setext 标题路径；不规则标题级别回退；代码块里的伪标题；表格与围栏代码保持完整；列表、引用、HTML、缩进代码和分隔线分类；无标题和空文档；稳定输出；不可变集合；空值拒绝。每个用例都检查章节拼回文档、块拼回章节，并检查字符区间连续且等于原文切片。

`RagMarkdownSegmentationRealCorpusSmokeTests` 默认跳过，传入 `rag.snapshot.root` 才串联 Task 1、2、3。2026-08-12 对真实快照的结果为：378 篇规范文档全部解析成功，得到 3,398 个章节和 21,899 个原始结构块；每篇文档都通过逐字符无损断言。

Task 4 的自动化验证分三层：

- `RagEmbeddingDomainTests` 覆盖向量数组防御性复制、结果不可变、非有限数值和维数不一致。
- `RagEmbeddingConfigurationTests` 覆盖默认关闭、Ollama 属性绑定与装配，以及未实现 provider 的明确拒绝。
- `OllamaEmbeddingClientTests` 使用本机临时 HTTP 服务覆盖批量顺序、请求体、非法输入、HTTP 错误脱敏、错误向量数量/维数、服务不可用、超时和不安全配置。

`OllamaEmbeddingRealModelSmokeTests` 默认跳过，只有显式传入 `rag.embedding.smoke.enabled=true` 才调用本机 Ollama。2026-08-12 使用 `bge-m3` 实测 2/2 通过：1024 维；预热后单条查询约 129 ms、11 tokens；8 条文档约 370 ms、合计 124 tokens；相关文本余弦相似度 0.7409，高于不相关文本的 0.4950。第二个用例证明超长输入在 `truncate=false` 下明确失败，而不是静默丢失正文。

真实模型人工验证命令：

```powershell
$env:JAVA_HOME='E:\JDK\JDK21'
& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' `
  '-Drag.embedding.smoke.enabled=true' `
  '-Drag.embedding.model=bge-m3' `
  '-Drag.embedding.expected-dimensions=1024' `
  '-Dtest=OllamaEmbeddingRealModelSmokeTests' test
```

前置条件是先启动 `E:\Ollma\ollama.exe serve`，并能在 `ollama list` 中看到 `bge-m3:latest`。预期两个 smoke 都通过并打印维数、耗时、token 合计和两组相似度；若失败，先确认 `http://127.0.0.1:11434` 可访问、模型名称一致，再根据三类 Embedding 错误码判断配置、请求还是响应问题。测试不写知识库、数据库或向量索引，无需清理数据。

Task 5 的自动化验证分四层：

- `RagTokenCountTests` 验证上下文判断和非法数据拒绝。
- `BgeM3TokenCounterTests` 验证用途与统计、空白/关闭、100 次并发调用被安全序列化、资源缺失、摘要不符、模型错误和原生失败包装。
- `RagTokenizationConfigurationTests` 验证默认关闭、属性绑定和启用但文件缺失时明确启动失败。
- `BgeM3TokenCounterRealModelSmokeTests` 默认跳过；显式启用后用官方文件校验五类短文本确定计数、逐条对照 Ollama，并验证超过 DJL 默认 512 的长文本没有被静默截断、超过 8192 的文本能返回完整计数并标记超限。

Task 5 人工验证命令：

```powershell
$env:JAVA_HOME='E:\JDK\JDK21'
& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' `
  '-Drag.tokenization.smoke.enabled=true' `
  '-Drag.tokenization.tokenizer-path=.rag-models/bge-m3/tokenizer.json' `
  '-Dtest=BgeM3TokenCounterRealModelSmokeTests' test
```

前置条件是本地文件摘要匹配，并启动 Ollama 且存在 `bge-m3:latest`。预期 3/3 通过、没有 `modelMaxLength: 512` 警告。失败时先运行 `Get-FileHash -Algorithm SHA256 .rag-models\bge-m3\tokenizer.json`，再检查 `http://127.0.0.1:11434/api/tags`；测试不修改知识库、数据库或索引，无需清理。

Task 6 的规则测试与真实语料人工验证命令：

```powershell
$env:JAVA_HOME='E:\JDK\JDK21'
& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' `
  '-Dtest=RagTextChunkerTests,RagChunkingDomainTests' test

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' `
  '-Drag.snapshot.root=C:\Users\Administrator\Desktop\output\exported' `
  '-Drag.tokenization.tokenizer-path=.rag-models/bge-m3/tokenizer.json' `
  '-Dtest=RagTextChunkingRealCorpusSmokeTests' test
```

Task 8 补充后第一条预期 22/22 通过。第二条不需要启动 Ollama 或联网，只要求真实 exported 和官方 tokenizer 文件；预期生成 3,667 个 chunk、137 个结构片段、最大 768 token，`TABLE_CELL_SAFE_BOUNDARIES=4`，并且 oversized/split failure 都为 0。测试同时验证每个片段的原文等于文档对应字符区间，以及所有非空块进入 chunk 或诊断。失败时收集控制台统计和 surefire 报告；测试只读快照，不写数据库或索引，无需清理。

Task 8 的规则、容量和真实模型人工验证命令：

```powershell
$env:JAVA_HOME='E:\JDK\JDK21'
$env:MAVEN_OPTS='-Xms64m -Xmx512m -Xss512k -XX:+UseSerialGC -XX:ActiveProcessorCount=2 -XX:CICompilerCount=2'

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' `
  '-DargLine=-Xms64m -Xmx512m -Xss512k -XX:+UseSerialGC -XX:ActiveProcessorCount=2 -XX:CICompilerCount=2' `
  '-Dtest=RagChunkEmbeddingProcessorTests,RagChunkEmbeddingDomainTests' test

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' `
  '-DargLine=-Xms64m -Xmx512m -Xss512k -XX:+UseSerialGC -XX:ActiveProcessorCount=2 -XX:CICompilerCount=2' `
  '-Dtest=RagChunkEmbeddingRealCorpusSmokeTests' `
  '-Drag.snapshot.root=C:\Users\Administrator\Desktop\output\exported' `
  '-Drag.tokenization.tokenizer-path=.rag-models/bge-m3/tokenizer.json' `
  '-Drag.embedding.smoke.enabled=true' test
```

第一条预期 9/9 通过，其中容量用例必须显示 3,667 条按 459 批完成。第二条前需启动 Ollama 并安装 `bge-m3:latest`，建议先关闭 IDEA；预期打印 `corpusChunks=3667, sampleChunks=2, batches=2, dimensions=1024, oversized=0, splitFailures=0`。真实 smoke 只选两条不超过 128 token 的真实 chunk、每批 1 条，用于证明 Task 1→8 的真实链路与稳定对应，不用本地 CPU 对 3,667 条做长时间推理。失败时查看断言中的 `RagEmbeddingBatchFailure`，并收集 surefire 报告、可用内存和 Ollama `/api/tags`；测试不写数据库或索引，无需清理业务数据。

Task 9 的规则与真实容量人工验证命令：

```powershell
$env:JAVA_HOME='E:\JDK\JDK21'
$env:MAVEN_OPTS='-Xms64m -Xmx768m -Xss512k -XX:+UseSerialGC -XX:ActiveProcessorCount=2 -XX:CICompilerCount=2'

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' -q `
  '-Dtest=RagIndexConfigurationTests,RagLuceneIndexPublisherTests' test

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' -q `
  '-Dtest=RagLuceneIndexRealCorpusSmokeTests' `
  '-Drag.snapshot.root=C:\Users\Administrator\Desktop\output\exported' `
  '-Drag.tokenization.tokenizer-path=.rag-models/bge-m3/tokenizer.json' test
```

第一条预期 8/8 通过；它只写 JUnit 临时目录，并验证第二版本原子切换、旧版本保留，以及不完整、错位或有上游诊断的输入不会创建新根目录。第二条不要求 Ollama 或联网，预期打印 `documents=378, sources=459, chunks=3667, vectors=3667, dimensions=1024`；测试构造与真实 chunk 一一对应的确定性假向量，只验 Task 9 的持久化与发布，不假装验证模型语义质量。JUnit 会清理临时索引。

部署目录的人工检查应使用一个专用测试目录，避免覆盖将来正式索引：先设置 `RAG_INDEX_ENABLED=true` 与 `RAG_INDEX_ROOT_DIRECTORY=<测试目录>`，通过调用代码执行一次完整 publish；随后检查 `CURRENT` 只含一个 `idx_*`，该目录位于 `versions`，`manifest.json` 数量和模型正确，`.staging` 为空。故意传入 `completed=false` 的结果时 `CURRENT` 必须不变。失败时收集四项：异常错误码与安全消息、`CURRENT` 内容、`versions`/`.staging` 目录清单、目标磁盘是否支持原子移动。测试目录确认无用后可整体删除；不要删除仍被 `CURRENT` 指向的正式版本。

Task 10 的规则与真实语料人工验证命令：

```powershell
$env:JAVA_HOME='E:\JDK\JDK21'
$env:MAVEN_OPTS='-Xms64m -Xmx768m -Xss512k -XX:+UseSerialGC -XX:ActiveProcessorCount=2 -XX:CICompilerCount=2'

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' -q `
  '-Dtest=RagBm25RetrieverTests' test

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' -q `
  '-Dtest=RagBm25RealCorpusSmokeTests' `
  '-Drag.snapshot.root=C:\Users\Administrator\Desktop\output\exported' `
  '-Drag.tokenization.tokenizer-path=.rag-models/bge-m3/tokenizer.json' test
```

第一条预期 6/6 通过，覆盖中文命中、来源恢复、workspace 过滤、topK、无词项空结果、输入错误、无 current、坏 manifest 和新版本切换。第二条不需要 Ollama 或联网，会在 JUnit 临时目录重建真实索引；预期打印 `documents=378, chunks=3667, workspace=软件部_AI应用, query=白盒测试, hits=10`，重复查询的 hit 列表完全一致，并且每条至少有一个来源属于指定知识库。失败时收集异常错误码、`CURRENT`、manifest、查询文本、workspace 范围和 surefire 报告；JUnit 自动清理临时索引，不修改正式目录。

Task 11 的规则、真实语料容量和本地模型人工验证命令：

```powershell
$env:JAVA_HOME='E:\JDK\JDK21'
$env:MAVEN_OPTS='-Xms64m -Xmx768m -Xss512k -XX:+UseSerialGC -XX:ActiveProcessorCount=2 -XX:CICompilerCount=2'

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' -q `
  '-Dtest=RagVectorRetrieverTests,RagBm25RetrieverTests' test

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' -q `
  '-Dtest=RagVectorRealCorpusSmokeTests' `
  '-Drag.snapshot.root=C:\Users\Administrator\Desktop\output\exported' `
  '-Drag.tokenization.tokenizer-path=.rag-models/bge-m3/tokenizer.json' test

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' -q `
  '-Dtest=RagVectorOllamaSmokeTests' `
  '-Drag.embedding.smoke.enabled=true' test
```

第一条预期向量 6/6 和 BM25 6/6 一起通过，覆盖单次 QUERY 调用、向量排名、主/次来源 workspace、topK、模型错配、错误用途、上游失败、无 current、坏 manifest 和版本切换。第二条不调用 Ollama，会为真实 378 篇、3,667 chunk 构造确定性 1024 维向量，预期 top 10、目标 chunk 第一、score 1.0000。第三条前需启动 Ollama 且安装 `bge-m3`，只处理三篇短文档；预期 `chunk-database` 第一并打印模型、维数、score、query tokens 和两段耗时。三条都只写 JUnit 临时索引，结束后自动清理；失败时收集错误码、current/manifest、模型名与维数、workspace、命中列表和 surefire 报告。

Task 12 的规则、真实语料和本地模型人工验证命令：

```powershell
$env:JAVA_HOME='E:\JDK\JDK21'

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' `
  '-Dtest=RagHybridRetrieverTests,RagBm25RetrieverTests,RagVectorRetrieverTests' `
  '-DargLine=-Xmx768m -XX:+UseSerialGC' test

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' `
  '-Dtest=RagHybridRealCorpusSmokeTests' `
  '-Drag.snapshot.root=C:\Users\Administrator\Desktop\output\exported' `
  '-Drag.tokenization.tokenizer-path=.rag-models/bge-m3/tokenizer.json' `
  '-DargLine=-Xmx768m -XX:+UseSerialGC' test

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' `
  '-Dtest=RagHybridOllamaSmokeTests' `
  '-Drag.embedding.smoke.enabled=true' `
  '-DargLine=-Xmx768m -XX:+UseSerialGC' test
```

第一条预期混合 8/8、BM25 6/6、向量 6/6，共 20/20。重点检查精确 RRF、原始 score 不参与融合、单路候选、四级平局、最终 topK、次来源 workspace、纯标点向量恢复、非法参数、严格失败和 Embedding 中途切换 current。第二条预期 `378/3667/10`，首条 BM25/vector 都为 rank 1、RRF 为 `0.032787`；它写临时索引且不调用 Ollama。第三条要求本机已有 `bge-m3`，预期 `chunk-database` 第一且两路均 rank 1。失败时保留请求、options、indexVersionId、两路候选数/rank/score、RRF、模型信息和 surefire 报告；JUnit 临时目录自动清理。

Task 13 的规则测试和真实问题集人工验证命令：

```powershell
$env:JAVA_HOME='E:\JDK\JDK21'

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' `
  '-Dtest=RagEvaluationDatasetReaderTests,RagEvaluationMetricsCalculatorTests,RagRetrievalEvaluatorTests,RagHybridRetrieverTests,RagBm25RetrieverTests,RagVectorRetrieverTests' `
  '-DargLine=-Xmx768m -XX:+UseSerialGC' test

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' `
  '-Dtest=RagRetrievalEvaluationRealIndexSmokeTests' `
  '-Drag.evaluation.dataset=C:\rag-evaluation\retrieval-cases.jsonl' `
  '-Drag.index.root=C:\rag-index' `
  '-Drag.embedding.base-url=http://127.0.0.1:11434' `
  '-Drag.embedding.model=bge-m3' `
  '-Drag.embedding.expected-dimensions=1024' `
  '-DargLine=-Xmx768m -XX:+UseSerialGC' test
```

第一条当前预期 29/29，通过 JSONL/BOM/严格 UTF-8/重复与坏标注、手算宏平均、任意来源匹配、单题一次 Embedding、三路同版本和 Task 10–12 回归。第二条不会重建或修改索引，只读取 `rag.index.root` 下的 `CURRENT` 并调用 Ollama；运行前要让 JSONL 中的 workspace/UUID 对应这个索引。控制台应为 BM25、VECTOR、HYBRID 各打印一行同 version、同 case 数的 @10 HitRate/Recall/MRR。指标高低不是测试失败条件；先检查逐题标注是否正确，再比较路线。失败时收集 dataset 行号/case ID、原始 RAG 错误码、current/manifest、模型信息和 surefire 报告；评测不写业务数据，无需清理。

Task 14 的规则测试、全量回归和真实构建命令：

```powershell
$env:JAVA_HOME='E:\JDK\JDK21'

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' `
  '-Dtest=RagIndexBuildPipelineTests,RagSnapshotReaderTests,RagDocumentCanonicalizerTests,RagMarkdownSegmenterTests,RagTextChunkerTests,RagChunkEmbeddingProcessorTests,RagLuceneIndexPublisherTests' `
  '-DargLine=-Xmx768m -XX:+UseSerialGC' test

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' clean `
  '-DargLine=-Xmx768m -XX:+UseSerialGC' test

& 'E:\Maven\apache-maven-3.8.6\bin\mvn.cmd' `
  '-Dtest=RagIndexBuildPipelineRealCorpusSmokeTests' `
  '-Drag.pipeline.snapshot-root=C:\Users\Administrator\Desktop\output\exported' `
  '-Drag.pipeline.index-root=C:\rag-index' `
  '-Drag.tokenization.tokenizer-path=.rag-models/bge-m3/tokenizer.json' `
  '-Drag.embedding.base-url=http://127.0.0.1:11434' `
  '-Drag.embedding.model=bge-m3' `
  '-Drag.embedding.expected-dimensions=1024' `
  '-DargLine=-Xmx768m -XX:+UseSerialGC' test
```

Task 15 完成后的相关定向集合为 49/49，覆盖范围分类、导出状态、报告拆分、RAG 读取，以及 pipeline 接受主动排除和拒绝真实失败。完整回归共 338 个测试，319 通过、19 个条件跳过。第三条会写指定索引目录，所以先确认路径；当前旧 exported 的预期结果仍是报告 20 条源覆盖失败并保持 `C:\rag-index`/`CURRENT` 不存在。用新版重新同步后，应先看到预计 19 条 `sourceExclusions`；只有 `.xlsx` 成功且 `coverageFailures=0` 后，真实构建才应看到唯一版本、零扫描/切块诊断、相等的 chunk/向量数、全部规范文档被切块、1024 维和最终索引目录。补齐后的数量必须以新快照为准，不能继续套用旧的 459/378/3,667。若失败，收集 pipeline 错误码、阶段、四组扫描数量、首个 issue 或失败批次、`_export-report.json`、Ollama 状态和 surefire 报告；成功测试会保留 `C:\rag-index`，需要清理时只能在确认不再使用后处理该明确目录。

人工验证可以在 JShell、后续调用服务或测试中创建扫描器，检查四个结果列表。预期顶层文档 `reference=false`，引用文档具有直接父 UUID；新版报告中的明确排除只进入 `sourceExclusions`，真实失败只进入 `coverageFailures`。失败时先按知识库和相对路径检查 `README.md`、`manifest.json` 或 `_export-report.json`。扫描只读，不需要清理或恢复数据。

## 8. Task 1 实现记录：统一读取 exported 快照

- 背景：Task 前没有 RAG 代码。如果让切块器或 Lucene 直接遍历 exported，每一层都会重复承担路径、manifest、引用和局部失败语义，出现漏答时难以判断问题位于读取、切块还是检索。
- 目标与验收：多个知识库快照能够被转换为稳定 Java 对象；局部坏文档隔离；引用和源覆盖缺口不丢失；不修改源数据。
- 方案取舍：最终采用单一纯 Java `RagSnapshotReader` 加独立 domain record，不创建只有一个实现的 `Service/Impl`。最初版本把所有类型平铺在 `rag.ingestion`，用户验收时指出目录耦合，随后按现有项目结构拆成 `component` 与 `domain`。仍然保留所有出现位置，不在 ingestion 去重。
- 关键实现：`rag/component/RagSnapshotReader` 只放文件读取方法；`rag/domain/internal` 只放结果数据；`rag/domain/enums` 只放局部问题枚举。读取器使用 `Files.walkFileTree`、Jackson 和 JDK `MessageDigest`，没有引入新依赖。
- 异常路径：根边界、遍历和容量错误复用 `common.exception.BusinessException`，并在公共 `ErrorCode` 增加三个 RAG 错误码；文档和报告级问题仍进入 RAG 结果中的 issues；引用父文档损坏时子引用继续返回但父 UUID 为空。
- 自动化证据：`RagSnapshotReaderTests` 6 个测试通过；带真实根目录运行读取测试和 smoke 时共 7 个测试通过并验证 459/20/0；结构调整后完整 `mvn test` 共 196 个测试，194 通过、0 失败、0 错误、2 个条件 smoke 跳过。
- 兼容性：未修改导出目录格式、数据库、接口、配置和已有模块。`application.yml` 没有被本 Task 修改。
- 后续边界：Task 1 验收后才能规划或实施 `rag.processing`；当前代码没有预先进行清洗、去重或切块。

## 9. Task 2 实现记录：保守规范化与全局精确去重

- 背景：Task 1 会有意保留顶层、引用和跨知识库的每个出现位置。若后续切块直接消费这 459 个对象，相同正文会重复生成 chunk、放大索引并让重复召回挤占候选名额。
- 目标与验收：在不破坏 Markdown 的前提下消除纯格式差异并合并完全相同的正文；所有不同来源仍可追溯；同一输入无论枚举顺序如何都得到相同结果。
- 方案取舍：没有采用 Markdown AST 重写、空白折叠、标题清洗、相似度或模型去重，因为它们可能改变代码、表格或业务语义并增加效果调试变量。首版只处理 BOM 和换行符，以“规范化 SHA-256 + 全文相等”作为合并条件。
- 关键实现：`rag/component/RagDocumentCanonicalizer` 提供单一 `canonicalize` 方法；`RagDocumentSource`、`RagCanonicalDocument`、`RagCanonicalizationResult` 只承载结果。处理器没有 Spring 注解、外部服务、数据库和新依赖。
- 数据流：`RagSnapshotScanResult.documents()` 进入处理器；每个正文规范化并分组；每组来源稳定排序；组装规范文档和全局统计；后续切块应消费 `RagCanonicalizationResult.documents()`，不要重新扫描 exported。
- 异常与边界：空列表合法；列表或元素为空立即拒绝；Task 1 的合法对象不会在单篇级别部分失败。哈希相同后仍核对完整字符串，避免仅凭摘要合并。完全重复的来源记录只保留一份，但输入与重复统计仍按传入出现次数计算。
- 自动化证据：`RagDocumentCanonicalizerTests` 13/13 通过；Task 1 + Task 2 真实语料联合测试 21/21 通过，结果为读取 459、规范文档 378、重复出现 81、来源 459、覆盖失败 20、扫描 issue 0；完整 `mvn test` 共 210 个测试，207 通过、0 失败、0 错误、3 个条件 smoke 跳过。
- 兼容性与限制：没有修改 exported、Task 1 契约、配置、数据库、HTTP 或其他业务模块。当前是全量内存处理，只做精确正文去重；图片链接会保留，但图片内容仍不可检索。
- 人工验证：设置 `-Drag.snapshot.root=<exported 根目录>` 运行两个真实 smoke；观察控制台的 `input/canonical/duplicates/sources`，并确认 `input = canonical + duplicates` 且 `sources` 等于需要保留的不同来源数。失败时先看 Task 1 的 issues/coverageFailures，再检查规范化测试是否失败；整个过程只读，无需清理数据。
- 后续边界：Task 2 已在真实快照和完整回归均通过后由用户验收。本 Task 没有实现切块、索引、检索或模型调用，也不自动进入下一 Task。

## 10. Task 3 实现记录：Markdown 结构解析

- 背景：真实 378 篇规范文档中有 248 篇标题、95 篇围栏代码和 252 篇表格，最长正文约 39,188 字符。若直接按固定字符切分，标题可能与正文分离，表格和代码可能从中间断开。
- 目标与验收：把规范文档变成带标题路径、结构类型和原文位置的章节/块地图；不设置最终 chunk 尺寸；全部正文逐字符无损且结果稳定。
- 方案取舍：采用成熟 flexmark AST 和表格扩展，不用正则手写 Markdown 语法。Task 3 当时尚未确定 Embedding 模型，因此没有引入模型 tokenizer；把“理解结构”和“控制 token 尺寸”分开，后续换模型不需要重写解析器。
- 关键实现：`rag/component/RagMarkdownSegmenter` 提供单一 `segment` 方法；`rag/domain/internal` 保存结构结果；`rag/domain/enums/RagMarkdownBlockType` 保存块类型。没有新增 Service/Impl、Controller、Spring Bean、配置或数据库。
- 数据流：`RagCanonicalizationResult.documents()` 进入解析器；每篇正文由 flexmark 建立 AST；标题形成章节边界与标题栈；顶层 AST 节点形成块；间隙形成 `BLANK_LINES/OTHER`；最终返回 `RagSegmentationResult`。
- 无损与稳定性：章节和块只用原文字符区间切片，不重新渲染。测试要求区间从 0 连续覆盖到全文末尾、互不重叠；输入顺序变化不影响文档顺序和稳定 ID。
- 异常与边界：空输入合法；空文档保留一个空章节；输入列表或元素为空立即拒绝。flexmark 对合法字符串提供 AST，未识别内容通过字符间隙保留，不会静默删除。
- 自动化证据：规则测试 10/10 通过；Task 1→2→3 真实链路 32 个测试通过，其中 378 篇文档解析为 3,398 个章节、21,899 个块且正文零丢失；完整 `mvn test` 共 221 个测试，217 通过、0 失败、0 错误、4 个条件 smoke 跳过。
- 兼容性与限制：新增 flexmark 0.64.8 及表格扩展；没有修改 Task 1/2 契约、exported、配置、数据库或其他业务模块。当前结果不是最终检索 chunk，结构块仍可能超过未来模型的 token 上限。
- 人工验证：设置 `-Drag.snapshot.root=<exported 根目录>` 运行 `RagMarkdownSegmenterTests,RagMarkdownSegmentationRealCorpusSmokeTests`；预期 378/3398/21899 且 `BUILD SUCCESS`。可在 Debug 中抽查 `headingPath`、块类型和字符区间；测试只读快照，无需清理。
- 后续边界：Task 3 已经用户验收。token 计算、尺寸控制、overlap 和超长结构拆分必须作为新的小 Task 单独规划并审批。

## 11. Task 4 实现记录：通用 Embedding 模型适配

- 背景：Task 3 之后需要先确定模型契约，后续才有依据设计 token 尺寸和向量索引。用户当前使用本地 `bge-m3`，但未来可能切到线上模型；若调用方直接写死 Ollama 协议，切换 provider 时会连带修改切块、索引和检索代码。
- 目标与验收：用一个稳定 Java 接口表达“输入一批文本，按原顺序返回模型向量”；本地 Ollama + `bge-m3` 可真实调用；配置默认不影响普通启动；错误和模型不匹配能够明确失败；保留但不实现线上扩展点。
- 方案取舍：采用 `RagEmbeddingClient` 加 provider adapter，而没有引入完整插件体系或第三方 AI 框架。当前只有两个可逆实现点：配置选择 provider，适配器转换 HTTP 协议。`OPENAI_COMPATIBLE` 仅占位，避免用未测试的假通用实现掩盖线上厂商差异。
- 关键实现：`RagEmbeddingProperties` 保存通用参数；`RagEmbeddingConfiguration` 在显式启用后装配客户端；`OllamaEmbeddingClient` 使用 JDK `HttpClient` 调用 `/api/embed`；三个 record 保存模型、向量和统计；公共 `ErrorCode` 增加配置、请求和响应三类错误。
- 数据流：未来最终 chunk 或查询文本进入 `embed`；客户端校验输入并发送批量请求；Ollama 返回 JSON 浮点数组；适配器检查数量、顺序、1024 维和有限数值；调用方收到不可变 `RagEmbeddingResult`。Task 4 没有把现有结构块直接送入模型。
- 安全与失败：不跟随重定向，不接受 URL 内账号、查询、片段或额外路径；响应上限 16 MiB；错误响应正文不向外泄露；`apiKey` 不进入 `toString`；超长文本不允许静默截断。客户端不重试，避免隐藏持续配置错误或重复放大本地模型负载。
- 自动化证据：Task 4 默认定向测试 14 个，12 通过、0 失败、0 错误、2 个真实模型 smoke 跳过；显式调用本机 `bge-m3` 时 2/2 smoke 通过；完整 `mvn test` 共 235 个测试，229 通过、0 失败、0 错误、6 个条件 smoke 跳过。
- 兼容性：没有修改 `application.yml`、数据库、Controller、Task 1/2/3 契约或已有业务模块。Embedding 默认关闭，未运行 Ollama 时应用仍可正常启动。
- 人工验证：启动 Ollama 并执行本节 smoke 命令，检查 `model=bge-m3`、`dimensions=1024`、相关相似度高于不相关相似度，且超长文本用例通过预期失败断言。耗时只代表当前 Ryzen 7 6800H、约 14 GiB 内存、无 NVIDIA GPU 的一次预热后结果，不是生产 SLA。
- 后续边界：Task 4 已由用户验收并提交。Task 5 在其上增加精确计数，但没有生成最终 chunk。任何模型切换都需要重新校准 tokenizer，并在已有索引后建立新索引版本和全量重建向量。

## 12. Task 5 实现记录：官方 tokenizer 本地精确计数

- 背景：Ollama 的 `/api/embed` 虽然返回 token 合计，但每次都会完整计算向量，而且批量响应不能告诉每条文本各占多少 token。用它遍历数千个候选 chunk 会慢，也无法稳定控制单条边界。
- 目标与验收：使用与当前 `bge-m3` 一致的官方 tokenizer 在本地逐条精确计数；包含特殊 token；不做向量推理；长文本不静默截断；资源和运行错误明确；默认不影响应用启动。
- 方案取舍：采用成熟的 DJL Hugging Face tokenizers 0.34.0，而不是手写 SentencePiece/BPE，也没有让 Java 进程调用 Python。线上模型 tokenizer 暂不抽象成假通用配置；稳定接口只表达计数，当前实现明确绑定并校验 `bge-m3`。
- 关键实现：`RagTokenCounter` 定义接口；`BgeM3TokenCounter` 管理本地文件、摘要、DJL 原生资源、串行编码和关闭；`RagTokenCount` 只承载结果；`RagTokenizationProperties/Configuration` 提供默认关闭的条件装配；公共错误码新增配置与运行两类。
- 数据流：后续最终切块器把候选 Markdown 文本逐条传给 `count`；计数器加入 `<s>`/`</s>` 后返回完整 token 数和 8192 上限；调用方据此决定继续组合还是拆分。Task 5 没有读取 Task 3 列表，也没有替调用方选择 chunk 策略。
- 安全与完整性：官方文件保存在 `.rag-models/` 并被 Git 忽略；加载前检查非符号链接、64 MiB 大小上限和固定 SHA-256；显式关闭 DJL 截断与遥测探测；运行时不联网、不下载模型、不记录正文。
- 缺陷发现与修正：首次短文本校准虽然一致，但 DJL 日志暴露默认 `modelMaxLength=512`。新增长文本 smoke 后确认这个默认值会破坏精确计数，随后加载参数改为 `truncation=false`、`modelMaxLength=8192`；约 700 词样本最终计数大于 512 且与 Ollama 一致，超过 8192 的样本也不会被截断，而是由结果明确标记超限。
- 自动化证据：默认定向测试 14 个，11 通过、0 失败、0 错误、3 个真实 smoke 跳过；显式官方 tokenizer + 本机 Ollama 校准 3/3 通过；完整 `mvn test` 共 249 个测试，240 通过、0 失败、0 错误、9 个条件 smoke 跳过。
- 兼容性：没有修改 `application.yml`、数据库、Controller、Task 1–4 契约或 exported。新增依赖只在启用或直接构造计数器时加载原生 tokenizer；普通应用仍可在没有模型文件、没有 Ollama 的环境启动。
- 人工验证：运行本节命令，检查 3/3 和 `BUILD SUCCESS`；文件摘要不匹配时计数器应拒绝启动，不能通过修改预期摘要绕过。测试结束只释放进程内资源，不产生需要清理的数据。
- 后续边界：Task 5 已由用户验收并提交。Task 6 使用本计数器控制基础 chunk，仍不负责拆分超长表格、代码和列表。

## 13. Task 6 实现记录：基础结构化切块

- 背景：Task 3 只有结构地图，Task 5 只有精确尺子；若直接把章节或块送去 Embedding，短块会过碎，长块又可能超过模型限制，来源和 overlap 也没有统一契约。
- 目标与验收：生成不跨章节、默认不超过 768 token 的稳定 chunk；标题路径计入模型输入；overlap 只复用完整块且最多 96 token；所有普通内容可追踪，超长结构不静默截断。
- 方案取舍：采用结构优先的贪心组装，不采用固定字符窗口、句子正则或递归字符串切分。512 只是结束当前组的目标，768 才是硬限制；这样优先保留 Markdown 表格、代码、列表和段落完整性。真实超长结构先诊断，再按类型单独设计。
- 关键实现：`RagTextChunker` 是无 Spring 注解的具体方法类；四个 domain record 分别承载配置、chunk、超长块和汇总。没有新增依赖、配置文件、Service/Impl、Controller、数据库或索引。
- 数据流：`RagSegmentationResult` 进入切块器；章节内结构块变为单元并按 token 组合；后续组可复用前组尾部完整单元；结果中的 `embeddingText` 供未来向量生成，document/section/block/offset 元数据供索引、引用和排障。
- 正确性边界：每次最终文本都重新精确计数；配置硬上限不能超过 tokenizer 上下文；overlap 同时受 96 和 768 双重限制；超长块是 overlap 屏障。测试验证每个非空 block ID 至少出现在 chunk 或 oversized 中。
- 自动化证据：规则与 domain 测试 9/9 通过。真实 Task 1→2→3→5→6 联合 smoke 处理 378 篇规范文档，生成 3,530 个 chunk，P50=132、P95=523、最大 767；58 个超长结构为 TABLE=33、FENCED_CODE=22、LIST=3；内容覆盖与全部上限断言通过。完整 `mvn test` 共 259 个测试，249 通过、0 失败、0 错误、10 个条件 smoke 跳过。
- 兼容性：没有修改 Task 1–5 契约、exported、`application.yml`、数据库或其他业务模块；默认规则只存在于显式构造的 `RagChunkingOptions` 中，应用启动不会自动扫描或切块。
- 人工验证：执行本节两条命令。真实 smoke 不调用 Ollama；若 chunk 最大值超过 768 或内容覆盖失败，应先检查 tokenizer 文件和 `RagTextChunker` 组合逻辑，不能通过放宽断言掩盖。
- 后续边界：Task 6 已由用户验收。下一步推荐优先处理 58 个超长结构，保证全部文本都能进入 Embedding；Task 7 方案仍需单独审批，当前没有实现类型化拆分或索引。

## 14. Task 7 实现记录：超长结构类型化拆分

- 背景：Task 6 在真实 378 篇文档中留下 58 个无法生成向量的结构块，分别是 33 个表格、22 个围栏代码和 3 个列表。若直接开始索引，这些内容会确定性缺失。
- 目标与验收：在不破坏 Markdown 原子结构、不放宽 768 token 上限的条件下，把每个超长结构转换为合法 chunk，或者返回比 `RagOversizedBlock` 更具体的无法安全拆分原因；片段必须能追踪原 block、顺序和真实字符区间。
- 方案取舍：没有使用通用字符窗口。表格按完整数据行并重复表头；代码优先按空行组，失败后按完整代码行；列表按顶层项，嵌套内容随父项。单行、单项仍超限时拒绝截断，因为随意拆单元格或代码行会破坏语义和可读性。
- 关键实现：三个具体 splitter 和一个分派器位于 `rag/component/splitter`；策略、失败原因位于 `rag/domain/enums`；片段、结果和失败 record 位于 `rag/domain/internal`。实体只承载数据，算法全部留在方法类，没有 Service/Impl、Controller、配置、数据库或新依赖。
- 数据流：`RagTextChunker` 发现单块超限后调用分派器；成功片段作为独立且禁止 overlap 的块单元进入既有 chunk 输出；失败则同时写入兼容的 `oversizedBlocks` 和新增 `splitFailures`。`RagTextChunk.blockFragments` 保存片段元数据。
- 原文与模型文本：首尾真实围栏和首个表头可以位于原片段；后续片段所需的重复表头/围栏保存在 `embeddingPrefix/embeddingSuffix`。因此 `embeddingText` 始终是合法、带上下文的模型输入，而 `rawMarkdown == 原文.substring(startOffset,endOffset)` 始终成立，引用不会指向虚构字符。
- 正确性与失败：每个最终片段重新调用官方 tokenizer 计数；超限绝不进入 chunk。失败原因区分不支持类型、Markdown 结构异常、重复结构上下文超限和原子部分超限。相同输入产生稳定片段顺序、ID 与 chunk 顺序。
- 自动化证据：组件与 domain 测试 17/17 通过，覆盖表格、代码空行组、代码逐行退化、列表嵌套、原子失败、区间、上下文和既有切块回归。完整 `mvn test` 共 267 个测试，257 通过、0 失败、0 错误、10 个条件 smoke 跳过。
- 真实语料证据：378 篇文档生成 3,663 个 chunk，P50=136、P95=582、最大 768；57/58 个原超长结构转换为 133 个片段，策略统计为表格 75、代码 52、列表 6。唯一失败是一个约 1,500-token 的完整表格数据行，明确记录为 `ATOMIC_PART_EXCEEDS_LIMIT`。
- 兼容性与限制：没有修改 exported、`application.yml`、Task 1–5、Embedding HTTP、数据库或其他业务模块。`RagTextChunk` 和 `RagChunkingResult` 增加内部字段，尚未形成公开 API。当前不拆普通段落、HTML、引用、缩进代码或表格单元格。
- 人工验证：执行本节 Task 6/7 共用的两条命令；检查 17/17、真实统计和 `BUILD SUCCESS`。若失败数增加，先根据 `splitFailures` 的 block ID、类型、策略和原因定位原文，不能通过放宽 768 或删除 smoke 断言掩盖。
- 后续边界：Task 7 已由用户验收并提交。Task 8 推荐实现 Embedding 批处理；批处理必须显式处理唯一的拆分失败，不能当作成功或静默丢弃，且仍需单独审批。

## 15. Task 8 实现记录：Embedding 顺序批处理

- 背景：Task 7 已产生 3,663 个合法 chunk，但 Task 4 的客户端只能接受单个受限批次。若每个调用方自己循环，很容易把 `rawMarkdown` 误送给模型、打乱 chunk 与向量对应、在中途失败后误把半成品当成完整结果，或丢掉唯一的结构拆分失败。
- 目标与验收：统一消费 `RagChunkingResult`，只向模型发送 `embeddingText`；使用 adapter 声明的最大批量顺序调用；稳定返回 chunk ID 与向量；首个失败后停止并返回完成前缀；保留全部上游诊断；3,663 条、batchSize=8 时必须准确调用 458 批。
- 方案取舍：选择无 Spring 注解的具体 `RagChunkEmbeddingProcessor`，没有建立 Service/Impl、Controller 或数据库任务。当前不做并发和重试，因为本地 CPU 模型资源有限，失败后的幂等、退避和索引版本发布尚未设计；先让每个失败批次可准确复现。
- 接口变化：`RagEmbeddingClient` 新增 `maxBatchSize()`，使编排只依赖通用容量声明；`OllamaEmbeddingClient` 返回已有 `rag.embedding.batch-size`。未来线上 adapter 可给出自己的 provider 限制，不需要修改编排算法。
- 数据与调用链：processor 先校验模型、容量和 chunk ID，再按原顺序抽取 `embeddingText`，用 `DOCUMENT` 调 `embed`。每批结果完整校验后一次性转成 `RagChunkEmbedding`，向量的 `inputIndex` 从批内序号转换为全局序号。批次成功才增加完成列表、token 合计和成功批次数。
- 失败语义：`BusinessException` 的具体错误码进入 `RagEmbeddingBatchFailure`，其他运行异常转为 `INTERNAL_ERROR`。失败批次中的任何向量都不会提交，后续批次不会调用；结果强制验证失败起点等于完成前缀长度、失败批次序号等于成功批次数。上游 `oversizedBlocks/splitFailures` 在成功和失败结果中都保留。
- 自动化证据：`RagChunkEmbeddingProcessorTests` 与 `RagChunkEmbeddingDomainTests` 共 9/9 通过，覆盖 3/3/1 稳定拆批、只发 `embeddingText`、失败即停、无半批提交、错误响应、重复 ID、容量非法、数组防御复制、不可变集合和完成/失败状态约束。3,663 条容量用例准确调用 458 批，最后一批 7 条。
- 真实语料证据：关闭 IDEA 后，真实 Task 1→8 链路生成 3,663 个 chunk；抽取前两条不超过 128 token 的真实 chunk，batchSize=1 顺序执行 2 批，得到 1024 维向量，合计 42 tokens，编排耗时约 3.2 秒，同时保留 1 个 oversized 和 1 个 `ATOMIC_PART_EXCEEDS_LIMIT`。完整回归 277 个测试，266 通过、0 失败、0 错误、11 个条件 smoke 跳过。
- 环境问题与处理：测试初期在 IDEA、Ollama 和 Maven 同时运行时，Windows 分页文件提交额度耗尽，JVM 在编译阶段两次无法分配原生内存；第一次较大的真实批次也因资源压力失败。关闭 IDEA、卸载后重新加载模型并限制 Maven JVM 后，真实 smoke 和全量回归通过。编排器在这些失败中均按设计返回第 0 批失败且没有半批结果。
- 兼容性：没有新增依赖、配置、数据库、HTTP 接口或索引，也没有修改用户现有 `application.yml`。`RagEmbeddingClient` 是内部接口；现有唯一实现和测试 fake 已同步实现容量方法。Task 8 结果仍仅存在内存中。
- 人工验收：执行本节两条命令，先确认规则 9/9，再确认真实统计中的 3,663/2/2/1024/1/1。若出现分页文件不足，先关闭 IDEA 等高占用程序或调整 Windows 分页文件，不要放宽结果断言；若 `completed=false`，根据失败对象的错误码、批次和 chunk ID 定位。
- 后续边界：Task 8 已完成验证并由用户验收。Task 9/Lucene 索引、向量持久化、失败恢复和并发批处理均未获执行批准，不能自动开始；下一步按用户已确认的“整批成功后原子发布索引”设计 Task 9 执行申请。

## 16. Task 8 补充实现记录：超长表格单元格安全拆分

- 背景：Task 7 按完整表格行拆分后，真实语料仍有 1 行约 1,500 token，导致 1 个 oversized 和 1 个 `ATOMIC_PART_EXCEEDS_LIMIT`。该行的最长单元格约 1,502 字符，含多组闭合 `span`、分号、句点和空白，存在可利用的自然安全边界。
- 目标与取舍：保留“完整行优先”；只有单行超限才选择可隔离的最长单元格。没有采用固定字符硬切，因为它可能切进 HTML、反引号代码、Markdown 链接或转义字符，也没有放宽 768 token 上限。
- 实现链路：`RagMarkdownTableSplitter` 发现完整行超限后调用 `RagMarkdownTableCellSplitter`。后者解析列边界，计算表头、同行短列与候选片段的完整模型 token，按安全边界贪心生成最长片段。每个模型片段重复表头和同行短列，但重复内容只进入 `embeddingPrefix/embeddingSuffix`；`rawMarkdown` 与 offset 只消费连续真实原文。
- 安全失败：状态扫描不在 HTML、反引号代码、Markdown 链接标签/目标和转义字符内部提供边界；未闭合 HTML、先闭合后打开的畸形 HTML、未闭合代码或链接、没有自然边界的超长原子内容继续返回 `ATOMIC_PART_EXCEEDS_LIMIT`。表格列解析支持有/无首尾 `|`，并忽略代码、HTML 标签、链接目标和转义的管道符。
- 自动化证据：`RagTextChunkerTests` 19/19、`RagChunkingDomainTests` 3/3，共 22/22 通过；覆盖稳定拆分、有效表格模型文本、闭合 `span`、多数据行连续 offset、无首尾竖线、链接目标与转义管道、无自然边界及畸形标记保守失败。Task 8 批处理 9/9 继续通过，3,667 条按 batchSize=8 精确形成 459 批，最后一批 3 条；完整回归 282 个测试，271 通过、0 失败、0 错误、11 个条件 smoke 跳过。
- 真实语料证据：378 篇规范文档生成 3,667 个 chunk，P50=136、P95=582、最大 768；137 个片段中新增 4 个 `TABLE_CELL_SAFE_BOUNDARIES`，0 oversized、0 split failure。真实 Ollama 小样本以 2 批返回 2 个 1024 维向量、42 tokens、约 2.0 秒，上游诊断为 0。
- 兼容性与边界：没有新增依赖、配置、数据库、HTTP 接口或索引，没有修改用户的 `application.yml`。对将来确实无法安全拆分的表格仍返回显式诊断；本补充不处理普通段落、图片/OCR、并发 Embedding 或索引发布。
- 人工验收：运行本节 Task 6/7 切块命令，检查 22/22 与真实 `3667/137/4/0/0`；再运行 Task 8 两条命令，检查 9/9、459 批以及真实 `3667/2/2/1024/0/0`。测试只读 exported，不写数据库和索引，无需清理。
- 当时的后续边界：本补充与 Task 8 验收时，Task 9/Lucene 尚未获执行批准，因此当时只允许规划；其后用户已单独批准并进入下方 Task 9 实现记录。

## 17. Task 9 实现记录：Lucene 全量索引与原子发布

- 背景：Task 8 的 3,667 个向量只存在于 JVM 内存，进程结束即丢失。若直接在一个固定 Lucene 目录中逐条写入并同时供查询读取，中途断电、向量批次失败或元数据错位都会让知识库看似更新成功，实际缺少部分内容。
- 目标与验收：一个 chunk 对应一个可重开的 Lucene document，同时保存可做 BM25 的中文文本、可做 cosine HNSW 的向量、精确知识库过滤字段和完整来源；只有整批构建和校验成功才切换 current；失败不能改变旧 current。
- 方案取舍：选用嵌入式 Lucene 10.5.1 的单物理索引，没有引入独立向量数据库或 OpenSearch。当前规模每库 300–1,000 篇短文档，一个索引即可通过重复 `workspace_key` 精确过滤；单独部署搜索集群只会增加运维和数据同步一致性成本。没有在 Task 9 实现 BM25/KNN 查询和 RRF，避免用“能写字段”冒充“检索效果已验证”。
- 配置：`application.yml` 新增默认关闭的 `rag.index.enabled` 和默认相对目录 `./data/rag-index`；环境变量 `RAG_INDEX_ENABLED`、`RAG_INDEX_ROOT_DIRECTORY` 可覆盖。`RagIndexConfiguration` 只在启用时创建发布器，Java 中没有开发机绝对路径。用户原有 DingTalk 配置改动被完整保留，不属于本 Task。
- 文档映射：`RagLuceneDocumentFactory` 写入 chunk/document/section/offset/token、原始 Markdown、模型文本、内容哈希和来源 JSON。`embedding_text` 用 SmartCN 分词；`embedding_vector` 用 `KnnFloatVectorField`、1024 维 `FLOAT32`、cosine。所有来源都写入精确过滤字段，因此正文跨知识库去重后仍能在任一来源知识库中命中。
- 输入闸门：发布器要求 `completed=true`、无失败批次、切块和 Embedding 两侧均零上游诊断；chunk 与向量的数量、全局序号、ID、维数必须逐项一致，chunk ID 必须唯一，每个被索引文档必须有规范来源。错误在 `prepareRoot()` 之前发生，不会留下一个看似开始的版本。
- 发布事务：进程路径锁和 `.publish.lock` 串行化发布；完整索引先写 `.staging`，随后写 manifest 并用 `DirectoryReader` 重开核对 document、vector、encoding 和 dimension；再原子移动到 `versions/idx_*`，最后通过临时文件原子替换 `CURRENT`。不支持 `ATOMIC_MOVE` 时拒绝发布，不用普通 move 降级。旧版本保持不可变并继续存在。
- 失败与恢复：输入、配置、构建、发布分别使用四个公共错误码。构建失败尽力删除 staging；第二次非法发布测试证明旧 `CURRENT` 和旧版本不变。若完整版本已移动但 `CURRENT` 切换失败，可能留下未引用的完整版本，它不会对读者可见；自动清理与保留策略留给后续独立 Task。
- 依赖处理：新增 `lucene-core` 与 `lucene-analysis-smartcn` 10.5.1。机器全局 Maven 设置把 `central` 镜像到缺少该版本的旧 HTTP Aliyun 仓库，因此项目 POM 用独立 ID 增加官方 HTTPS Maven Central；没有修改用户全局 Maven 配置。
- 自动化证据：配置和发布测试 8/8 通过，覆盖默认/部署配置、SmartCN、存储字段、workspace 精确过滤、向量维数与数量、二次发布切换、旧版本保留，以及不完整 Embedding、ID 错位、缺来源和上游诊断拒绝。完整 `mvn test` 为 298 个：285 通过、13 个条件 smoke 跳过、0 失败、0 错误；`git diff --check` 通过。
- 真实容量证据：真实 Task 1→7 得到 378 篇规范文档、459 条来源、3,667 个合法 chunk。测试按稳定 chunk ID 生成 3,667 个 1024 维非零假向量，在 JUnit 临时目录最后一次约 3.53 秒完成写入、manifest 落盘、重开和 current 解析；document/vector 数量、维数和知识库过滤命中全部正确。它没有调用 Ollama，因此证明的是索引容量与对应关系，不是向量语义效果。
- 人工验收：先运行本节两条命令，检查 8/8 与 `378/459/3667/3667/1024`。部署目录测试时检查 `CURRENT -> versions/idx_*`、manifest 与空 staging；失败时收集错误码、current 和目录清单。Lucene 的 `jdk.incubator.vector` 警告只是可选性能优化，当前不要求修改 JVM 启动参数。
- 兼容性与边界：没有数据库迁移、Controller、自动定时建索引、增量更新、查询、RRF、rerank、回答、ACL、OCR 或图片处理。当前历史版本不自动清理；索引模型变化必须整批重建。Task 9 已实现、完成验证、由用户验收并提交为 `43cddc0`；下一 Task 仍按独立范围推进。

## 18. Task 10 实现记录：BM25 文本召回 MVP

- 背景：Task 9 已经把 `embedding_text` 和来源字段写入不可变 Lucene 版本，但没有任何读取方法。若直接同时加入向量、RRF、rerank 和回答，关键词召回异常时无法判断是分词、过滤、融合还是模型问题。
- 目标与验收：从 `CURRENT` 指向的完整版本按中文自然语言执行 BM25；调用方必须指定一个或多个知识库；结果按分数返回原始 chunk 和完整来源；无索引、坏 manifest、非法输入和版本切换都有确定行为。
- 方案取舍：采用 Lucene Core 自带 `QueryBuilder` + Task 9 相同的 `SmartChineseAnalyzer`，不新增 query-parser 依赖。自然语言不会把冒号、星号或括号解释成查询语法。文本查询用 SHOULD 词项保留基础召回率，workspace 使用 FILTER 不污染分数。向量与 RRF 留给后续独立 Task。
- 代码结构：`RagBm25Retriever` 是 `rag/retrieval` 下的直接方法类，没有建立 Service/Impl 或 Controller。三个 record 分别保存规范请求、单条命中和汇总结果，实体只做不变量校验，不包含 Lucene 方法。
- 请求边界：查询 1–4,096 字符，workspace 1–100 个，topK 1–100。查询和 workspace 去首尾空白，重复 workspace 稳定去重；非法值统一抛 `RAG_RETRIEVAL_INPUT_INVALID`。workspace 是检索范围而非 ACL。
- 调用链：每次 search 解析 current 版本、读取并核对 manifest、打开 immutable reader、核对文档数、SmartCN 分词、构造 BM25 MUST + workspace FILTER、读取 topK 存储字段、Jackson 恢复来源，然后关闭全部 Lucene 资源。只有标点且没有词项时返回空列表。
- 版本一致性：一次方法调用在 reader 关闭前只使用一个目录；`CURRENT` 切换后下一次 search 才打开新版本。测试先查旧索引、发布新索引后再查，结果 version ID 与 current 一致，旧版本目录仍存在。
- 异常路径：新增输入、索引未就绪、索引无效和未预期检索失败四个公共错误码。manifest 缺失/坏 JSON/版本不符、reader 文档数不符或任一命中的存储字段损坏都会整次失败，不能静默丢掉坏 hit 后返回假完整结果。
- 自动化证据：`RagBm25RetrieverTests` 6/6 通过，覆盖中文排序和来源、多 workspace、topK、稳定查询、无词项、全部输入限制、无 current、坏 manifest 和版本切换。首轮版本夹具使用“旧版本/新版本”时因共享“版本”词正常命中，证明 SHOULD/BM25 语义生效；改为互斥词后版本断言通过。
- 真实语料证据：378 篇规范文档、3,667 chunk 的临时索引中，`workspace=软件部_AI应用` 查询“白盒测试”稳定返回 10 条，首条 score 7.0131，完整 search 约 98 ms，全部 hit 至少有一个指定知识库来源。测试向量是确定性假向量且没有调用 Ollama，结论只覆盖 BM25。
- 完整回归：Java 21、Maven 3.8.6、768 MiB 堆和串行 GC 下，`mvn test` 共 305 个测试，291 通过、14 个条件 smoke 跳过、0 失败、0 错误。Lucene Vector API 仍只有可选性能提示。
- 人工验收：运行本节两条命令，检查 6/6 与真实 `378/3667/10 hits`。手工调用时记录 request、result.indexVersionId、rank/score、来源 workspace；无 current 应返回 unavailable，损坏 manifest 应返回 invalid。测试临时目录由 JUnit 清理。
- 兼容性与边界：Task 10 当时没有依赖、配置、数据库、Controller、查询 Embedding、向量召回、RRF、rerank、回答、ACL、OCR 或图片变化。当前每次查询打开 reader，真实 98 ms 不是生产 SLA；Task 10 已实现、验证、由用户验收并提交为 `8ae78b5`。其后 Task 11 已单独获批并进入下方实现记录。

## 19. Task 11 实现记录：查询向量与 Lucene KNN 召回 MVP

- 背景：Task 10 只能按共同词召回。同义表达或没有共享词的语义相关内容可能漏掉，而 Task 9 已保存的 1024 维向量仍没有查询路径。若直接把 BM25、向量和 RRF 一起实现，真实效果异常时无法判断问题来自模型、KNN、workspace 过滤还是融合参数。
- 目标与验收：调用现有通用 Embedding 边界为一个问题生成 QUERY 向量；只在明确的一个或多个知识库内执行 cosine HNSW/KNN；返回与 BM25 相同的完整 chunk/来源；模型错配、索引损坏和上游模型失败必须可区分；真实小样本中语义相关文档排第一。
- 方案取舍：使用现有 Lucene 10.5.1 `KnnFloatVectorQuery` 的 filter 构造器，没有引入向量数据库、新依赖或全库召回后 Java 过滤。没有设置未经评测的相似度阈值，也没有直接相加 BM25 与 cosine score；本 Task 保留原始 topK，RRF 留给下一独立 Task。
- 代码结构：`RagVectorRetriever` 是直接方法类；`RagLuceneRetrievalSupport` 只抽取两路共用的 current/manifest/文档数/workspace/存储字段方法；`RagRetrievalIndexSnapshot` 和 `RagVectorSearchResult` 是独立 record。没有 Service/Impl、Controller 或 Spring 自动装配。`RagBm25Retriever` 的公共构造和 `search(request)` 保持不变，只把重复读取逻辑迁入 support。
- 数据流：先解析一次 current 得到 snapshot，再比较 `embeddingClient.model()` 与 manifest；匹配后只调用一次 `embed(List.of(query), QUERY)`，再核对响应用途、数量和模型。随后打开 snapshot reader，核对 document/vector 数量和维数，以 query vector + topK + workspace filter 执行 KNN，最后用公共 mapper 恢复排名、原文、offset、哈希、主来源和全部来源。
- 版本与过滤：一次 search 从模型校验到 reader 关闭只使用一个 snapshot。两个 retriever 有包内 snapshot 重载，未来融合器可先固定版本再执行两路。`workspace_key` 在索引里为每个去重文档的全部来源重复写入，因此按次来源知识库查询也能命中；主来源不保证等于过滤 workspace，完整 `sources` 才是覆盖事实。
- 异常：新增 `RAG_RETRIEVAL_MODEL_MISMATCH`。无 current、坏指针/manifest/计数/元数据继续使用 Task 10 的 retrieval 错误；Ollama 不可用、超时和坏响应保留原 Embedding 错误码；错误返回 DOCUMENT 用途归为 `RAG_EMBEDDING_RESPONSE_INVALID`。任何坏 hit 都让整次查询失败，不静默返回残缺结果。
- 自动化证据：`RagVectorRetrieverTests` 6/6 与 `RagBm25RetrieverTests` 6/6 联合通过。向量测试覆盖一次 QUERY 调用、语义向量排序、单/多 workspace、次来源过滤、topK、声明/返回模型错配、错误用途、Embedding 业务失败、null 请求、无 current、坏 manifest 和版本切换；BM25 回归证明公共 support 重构未改变 Task 10。
- 真实容量证据：Task 1→7 对真实快照得到 378 篇、3,667 chunk。测试按 chunk ID 生成稳定密集 1024 维向量，选择一个真实 chunk 的完全相同向量作为 query；`workspace=软件部_AI应用` 返回稳定 10 条，目标 chunk 第一、score 1.0000、完整 search 约 168 ms，全部结果至少有一个指定来源。该测试不调用 Ollama，只证明 KNN 容量、过滤和元数据链路。
- 真实模型证据：本机 Ollama `bge-m3` 为数据库恢复、请假、前端发布三篇短文档生成 DOCUMENT 向量，再为“数据库发生故障以后怎样使用备份恢复？”生成 QUERY 向量。数据库恢复 chunk 第一、score 0.8746；查询为 13 tokens，Embedding 约 130 ms，总 search 约 213 ms。它证明模型和 Lucene 链路可用，但三篇样本不是完整检索质量评测。
- 完整回归：Java 21、Maven 3.8.6、768 MiB 堆和串行 GC 下，`mvn test` 共 313 个测试，297 通过、16 个条件 smoke 跳过、0 失败、0 错误。Lucene 仍只有可选 `jdk.incubator.vector` 性能提示。
- 人工验收：运行本节三条命令。先检查 12/12，再检查真实 `378/3667/10/1.0000`，最后确认 Ollama 输出 `topChunk=chunk-database`。失败时按 retrieval/model/embedding 错误码分层定位，并保留 current、manifest、模型、workspace、命中与 surefire 报告；临时索引自动清理，不修改正式索引或数据库。
- 兼容性与边界：没有依赖、配置、索引格式、数据库、Controller、RRF、rerank、回答、ACL、OCR 或图片变化，也没有修改用户的 `application.yml`。当前每次向量查询执行一次模型推理并重新打开 reader；168/213 ms 都不是生产 SLA。Task 11 已实现、验证并由用户验收；其交付时 Task 12 尚未获批，后来由用户独立批准并进入下方实现记录。

## 20. Task 12 实现记录：BM25 + 向量 RRF 混合召回 MVP

- 背景：Task 10/11 已分别证明关键词和语义召回可用，但调用方会得到两个无法直接比较的列表。BM25 score 受词频和文档长度影响，Lucene KNN score 表示向量相似度；直接相加会让某一路仅因数值范围更大而支配结果。
- 目标与验收：在一个明确的 workspace 范围和同一个不可变索引版本上各取一批候选，用可复现的 RRF 合并为最终 topK；保留两路原始 rank/score；一路为空仍可返回，任一路真正失败则整次失败；current 在查询中切换不能混合两个版本。
- 方案取舍：默认 BM25/vector 候选各 100、`rrfK=60`，调用方可通过 `RagHybridSearchOptions` 显式调整。RRF 只计算 `sum(1/(rrfK+routeRank))`，没有 score 归一化、经验权重或阈值。当前规模一次最多融合 200 个唯一 chunk，引入搜索集群、并发执行或复杂插件边界没有收益。
- 代码结构：`RagHybridRetriever` 是 `rag/retrieval` 下的直接方法类；四个新 record 位于 `rag/domain/internal`。`RagRetrievedChunk` 把正文与来源从某一路 rank/score 中剥离，`RagHybridSearchHit` 再分别保存 BM25/vector 贡献。没有 Service/Impl、Controller、Spring Bean、配置类或数据库对象。
- 调用与数据流：先校验最终请求和候选深度，再用公共 support 解析一次 snapshot；BM25 使用候选请求执行 SmartCN/BM25，向量使用同一 snapshot 生成一次 QUERY Embedding 并执行 KNN。成功结果按 chunk ID 汇总；两路都出现的 chunk 必须具有相同正文、offset、标题和来源。最终按 RRF、路线数、最好 rank、chunk ID 排序并截取请求 topK。
- 版本与失败：测试在 Embedding 回调中发布新版本，混合结果仍返回旧 version ID、旧 BM25 hit 和旧 KNN hit，证明两个包内重载没有重新解析 current。模型错配等 `BusinessException` 原样传播；纯标点的 BM25 空列表不是失败，向量候选继续进入融合。当前不提供静默单路降级，避免用户误把模型故障当成完整混合检索。
- 自动化证据：`RagHybridRetrieverTests` 8/8，BM25/向量回归各 6/6，共 20/20。覆盖 RRF 精确值、raw score 隔离、单路候选、路线数/最好 rank/chunk ID 平局、final topK、默认诊断、次来源 workspace、纯标点、参数边界、模型失败和 current 切换。完整 `mvn test` 共 316 个测试，299 通过、17 个条件 smoke 跳过、0 失败、0 错误。
- 真实语料证据：真实 exported 生成 378 篇规范文档和 3,667 个 chunk。先取“白盒测试”的 BM25 第一名，再用该 chunk 的确定性 1024 维向量作为 query；混合 Top 10 的首条同时为 BM25 rank 1 和 vector rank 1，RRF `0.032787`，本次总查询约 114 ms，所有命中至少有一个来源属于 `软件部_AI应用`。该测试只证明容量、过滤和融合，不代表完整语义质量评测。
- 真实模型证据：本机 Ollama `bge-m3` 对数据库恢复、请假、前端发布三篇短文档运行混合查询。`chunk-database` 同时为两路 rank 1，RRF `0.032787`；query 为 13 tokens，Embedding 约 130 ms，总查询约 232 ms。三篇样本证明真实模型链路，不是生产 P50/P95。
- 人工验收：依次运行本节三条命令，检查 `20/20`、`378/3667/0.032787` 和真实模型 `chunk-database/rank1/rank1`。Debug 时重点查看 `indexVersionId`、`options`、两路候选数、每条贡献 rank/score 和最终 RRF；测试只读 exported、只写 JUnit 临时索引，不修改正式索引、数据库或配置。
- 兼容性与边界：没有新依赖、配置、索引格式、数据库、Controller、rerank、答案、ACL、OCR 或图片变化，也没有修改用户的 `application.yml`。路线顺序执行且都必须成功，候选深度最大 100；权重、降级、reader 缓存、并发路线和阈值应基于真实问题集另立 Task。Task 12 已由用户验收并提交为 `3fc2b35`，Task 13 只在其上增加离线诊断与评测。

## 21. Task 13 实现记录：检索质量评测基线 MVP

- 背景：Task 12 的规则、容量和三文档 smoke 能证明 RRF 计算及真实模型链路正确，却不能回答“默认 RRF 是否比 BM25 或向量更适合当前知识库”。若直接开发 reranker，效果变化将缺少可重复基线，也无法定位丢失发生在哪条路线。
- 目标与验收：用可版本管理的中文 JSONL 问题集标注期望来源；一次查询返回同一索引版本的 BM25、向量和 RRF 三路排名且只调用一次 Query Embedding；准确计算 HitRate、Recall、MRR@K，并保留每题每个目标的首次 rank；坏标注、路线失败或评测期间换索引必须明确终止。
- 方案取舍：标注主键选择 `workspaceKey + dentryUuid`，因为 UUID 比内容 hash/chunk ID 更能跨正文更新保持业务身份；可选 `chunkId` 支持需要精确段落的题。没有使用文档名做匹配，避免同名或重命名误判。没有实现 nDCG，因为当前只有二元相关标签；没有自动调参或质量阈值，避免用未经审核的少量问题把参数过拟合。
- 代码结构：实体继续分别放在 `rag/domain/internal`，路线枚举放在 `rag/domain/enums`。`rag/evaluation` 下只有三个直接方法类：`RagEvaluationDatasetReader` 读取数据，`RagEvaluationMetricsCalculator` 做匹配和公式，`RagRetrievalEvaluator` 编排逐题执行。没有 Service/Impl、Controller、Spring Bean、数据库表、配置项或新依赖。
- 检索改动：`RagHybridRetriever.searchWithTrace` 把原本内部已有的 `RagTextSearchResult`、`RagVectorSearchResult` 和 `RagHybridSearchResult` 包进 `RagHybridRetrievalTrace`；旧 `search` 改为取 trace 的 hybrid 结果，外部行为和错误保持不变。trace 校验三路 version、query、workspace 和候选深度，因此评测器无需再独立调用三次 retriever，也不会对同一道题执行两次本地模型推理。
- 数据读取：JSONL 文件必须是非符号链接、可读普通文件，大小 1 byte–5 MiB、最多 1,000 个非空行并严格使用 UTF-8；允许 BOM 和空白行。每行由 Jackson 解析成独立实体，case ID 必须唯一，问题与 workspace 满足检索上限，目标 workspace 必须包含在查询范围内；文档级和同文档 chunk 级标签不能重叠计数。
- 指标与诊断：每条路线只保留最大 cutoff 内的有序 chunk ID，并为每个目标记录第一个匹配 rank 和实际 chunk ID。匹配遍历 hit 的全部 `sources`。HitRate、每题 Recall 和 reciprocal rank 先按题计算，再对完整问题集宏平均；没有相关结果时贡献 0。报告对象再次校验 cutoff、case 数、路线集合和唯一 index version。
- 失败路径：数据文件错误使用 `RAG_EVALUATION_DATASET_INVALID` 并给出行号；直接方法的空/重复输入使用 `RAG_EVALUATION_INPUT_INVALID`；某题检索失败会包装为 `RAG_EVALUATION_FAILED`，消息保留 case ID 与原 retrieval/embedding 错误码。题间发现 `CURRENT` 变化时要求整份重跑，不计算跨版本指标，也不返回部分报告。
- 自动化证据：JSONL 读取 5 个、公式 1 个、临时 Lucene 端到端 3 个，加上混合 8 个、BM25 6 个、向量 6 个，共 29/29 通过。覆盖中文 fixture、BOM、严格 UTF-8、重复/坏标注、手算 HitRate/Recall/MRR、文档任意来源、每题一次 Embedding、三路同版本、错误 case ID 和旧检索行为。Java 21、Maven 3.8.6、768 MiB 测试堆与串行 GC 下完整 `mvn clean test` 共 326 个测试，308 通过、18 个条件 smoke 跳过、0 失败、0 错误。
- 人工验收：先复制测试 fixture 的字段结构，以当前 exported manifest 的 UUID 建立 20–50 条真实问题；人工核对“问题确实应该由目标文档回答”，再运行本节 real-index smoke。先看逐题 miss 是否为错标，再比较三路 @1/3/5/10；不要仅因合成测试 100% 就认定 RRF 参数有效。
- 兼容性与边界：Task 13 不修改用户的 `application.yml`、正式索引、索引 schema、模型适配、数据库或 HTTP。真实问题集内容没有自动从私有知识库生成或提交；仓库只保存三条合成格式夹具。当前顺序评测最多 1,000 题，每题一次模型调用；没有并发、续跑、部分报告、JSON 报告落盘、nDCG、reranker 或回答评测。Task 13 已实现、通过完整回归、由用户验收并提交。

## 22. Task 14 实现记录：全链路索引构建与真实索引发布

- 背景：Task 1–9 已分别实现读取、处理、Embedding 和原子发布，但只有 smoke 测试手工串联这些步骤。生产调用方若自行拼装，很容易忘记检查 `_export-report.json` 覆盖失败、扫描 issue、未产生 chunk 的文档或部分向量结果，最终把残缺语料发布成看似成功的 `CURRENT`。
- 目标与验收：提供一个直接 Java 方法顺序完成 exported 到 Lucene 的完整构建；只有所有来源和处理结果完整时才切换索引；成功返回可核对的统计与耗时；任何上游缺口都保持旧 `CURRENT`。
- 方案取舍：新增 `rag.pipeline.RagIndexBuildPipeline`，构造时只注入 `ObjectMapper`、`RagTokenCounter`、`RagEmbeddingClient` 和已有发布器，内部直接创建无状态组件。不建立 Service/Impl、Controller、调度器或通用工作流框架；exported 路径由 `build(Path)` 传入，索引路径继续沿用 `RagIndexProperties`，没有修改或写死 `application.yml`。
- 完整性闸门：扫描必须有文档且 coverage failure/issue 均为 0；规范化必须有结果；每篇规范文档必须至少产生一个 chunk，oversized/split failure 均为 0；Embedding 必须 completed、无失败批次且向量数等于 chunk 数。只有全部通过后才调用 Task 9 发布器，发布器仍会再次核对 ID、顺序、维数、来源和 Lucene 重开结果。
- 数据与日志：`RagIndexBuildReport` 保存来源、规范文档、重复、章节、块、chunk、向量、批次、token、模型和 publication；构造时将这些数量与 manifest 交叉校验。`RagIndexBuildTimings` 保存六阶段和总耗时。pipeline 只在扫描、切块和成功发布时写数量级 INFO 日志，不记录正文或向量。
- 异常路径：null 输入使用 `RAG_INDEX_PIPELINE_INPUT_INVALID`；可解释的不完整结果使用 `RAG_INDEX_PIPELINE_INCOMPLETE`；意外普通运行异常使用 `RAG_INDEX_PIPELINE_FAILED` 并保存阶段名。快照、tokenizer、Embedding 和索引已有 `BusinessException` 原样传播。发布前失败不会创建索引目录；发布阶段失败继续由 Task 9 保证旧 current 不变。
- 自动化证据：`RagIndexBuildPipelineTests` 7/7，通过临时 exported 与假模型验证成功报告和精确去重来源数，并验证 null 输入、覆盖失败、扫描 issue、不可安全拆分结构、模型失败和意外 tokenizer 错误；各类失败都在发布前停止，已有 current 内容不变。与 Task 1–9 联合回归共 66/66。
- 完整回归：Java 21、Maven 3.8.6、768 MiB 测试堆和串行 GC 下，`mvn clean test` 共 334 个测试，315 通过、19 个条件 smoke 跳过、0 失败、0 错误。新增真实构建 smoke 默认不带路径时跳过，不影响普通开发环境。
- 真实环境证据：本机官方 tokenizer 和 Ollama `bge-m3` 均存在，但当前 `C:\Users\Administrator\Desktop\output\exported` 报告 20 条源覆盖失败。显式运行 smoke 后 pipeline 在约 2 秒内返回 `RAG_INDEX_PIPELINE_INCOMPLETE`，没有进入全量 Embedding，磁盘确认没有创建 `C:\rag-index` 或 `CURRENT`。这是批准的严格行为，不是通过忽略报告修复的测试失败。
- 人工验收：先查看各知识库范围根目录的 `_export-report.json`，重新同步其中 20 条失败文档；运行 Task 1 真实 smoke，确认 `coverageFailures=0` 且 `issues=0`。然后运行本节真实构建命令，预期打印唯一版本、补齐后的实际来源/规范文档/chunk/批次数、相等的 chunk 与向量数和 1024 维，并检查 `C:\rag-index\CURRENT` 指向存在的 `versions/idx_*`。失败时保留错误码、阶段、报告、Ollama 状态、current 和目录清单。
- 兼容性与边界：没有新依赖、配置、索引 schema、数据库、HTTP 接口或用户 `application.yml` 变化。当前方法同步全量执行，无自动触发、互斥构建任务、取消、重试、恢复、增量、旧版本清理或进度持久化；完整真实模型索引尚因源覆盖缺口未生成。Task 14 已实现、通过可执行范围内的验证并由用户验收。

## 23. Task 15 实现记录：区分主动排除与真实导出失败

- 背景与目标：真实快照的 20 条 `failedDocuments` 中，19 条实际是当前文本产品范围明确不支持的 `.able/.dlink/.amind` 对象，只有 1 条 `.xlsx` 是本应导出却失败的文档。若继续把两类结果混为一谈，严格 pipeline 永远无法发布；若简单忽略全部失败，又会把真实缺文档的索引发布为完整版本。
- 契约选择：分类责任放在产生事实的钉钉导出端，新报告用 `excludedDocuments` 明确声明范围排除，原 `failedDocuments` 只表达真实覆盖失败。RAG 不根据文件扩展名二次猜测，也不重写旧报告，因此只有新版导出结果能够改变闸门判断。
- 数据对象：新增 `RagSourceExclusion`，保存 workspace key/name、UUID、文档名、相对来源路径、原因码和扩展名。`RagSnapshotScanResult` 从三组列表扩为 `documents/sourceExclusions/coverageFailures/issues` 四组；所有列表仍防御性复制并确定性排序。`RagIndexBuildReport` 新增 `sourceExclusions` 计数，使成功报告能说明有多少源对象被有意排除。
- 读取与兼容：`RagSnapshotReader` 分别解析报告中的 `excludedDocuments` 和 `failedDocuments`，对字段类型、条目对象和 `sourcePath` 数组沿用严格校验；任一坏报告仍形成 `INVALID_EXPORT_REPORT` issue。旧报告缺少 `excludedDocuments` 合法兼容为空，原 20 条失败不会被偷偷重分类。
- pipeline 行为：`sourceExclusions > 0` 是可接受的完整输入状态，日志和成功报告会记录数量；`coverageFailures > 0` 仍返回 `RAG_INDEX_PIPELINE_INCOMPLETE`，不调用 tokenizer、Embedding 或发布器，旧 `CURRENT` 保持不变。扫描 issue、漏切文档、切块诊断和向量失败的原有严格规则没有放松。
- 自动化证据：Task 15 相关 49 个测试全部通过，覆盖新版/旧版报告、分类字段、排序与不可变性、正常排除通过、普通失败阻断，以及导出端不能把无策略依据的文档伪装成 `EXCLUDED`。Java 21、Maven 3.8.6、768 MiB 测试堆和串行 GC 下完整 `mvn clean test` 共 338 个测试，319 通过、19 个条件 smoke 跳过、0 失败、0 错误。
- 真实快照证据：只读 smoke 得到 `documents=459`、`sourceExclusions=0`、`coverageFailures=20`、`issues=0`。这是旧磁盘报告的预期兼容结果；本 Task 没有调用真实钉钉、重新同步、生成全量 Embedding 或写正式 Lucene 索引。
- 人工验收：用新版代码重新同步相同知识库后，先检查 `_export-report.json`：预计 19 条非文本对象进入 `excludedDocuments`，`.xlsx` 不得进入排除列表。再运行快照 smoke，预计 `sourceExclusions=19`；若 `.xlsx` 仍失败，则 `coverageFailures=1` 且 pipeline 继续拒绝。只有该真实失败修复为 0 后才运行真实构建，并核对 `RagIndexBuildReport.sourceExclusions()` 与报告一致。
- 兼容性与边界：没有新依赖、配置、数据库迁移、索引 schema 或 HTTP 接口。文档交付模块仍只打包 `SUCCESS/SKIPPED`，所以 `EXCLUDED` 不会进入 ZIP，也不会进入其旧失败清单；本 Task 没有扩大到交付契约。以后支持新的顶层对象类型时，必须先在导出端实现并发布新快照，不能只放松 RAG 闸门。

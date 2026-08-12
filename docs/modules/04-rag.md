# 文本 RAG 模块开发者文档

## 1. 模块在完整链路中的位置

项目已经能把钉钉知识库导出为本地 `exported` 可读快照。文本 RAG 模块从这份快照开始工作，规划链路如下：

```text
钉钉 Wiki
  -> dingtalk 导出与 exported 快照
  -> RAG ingestion 快照读取（Task 1 已实现）
  -> rag.processing 保守规范化与精确去重（Task 2 已实现）
  -> rag.processing Markdown 结构解析（Task 3 已实现）
  -> rag.processing token 尺寸控制与最终切块（未实现）
  -> rag.index BM25 与向量索引（未实现）
  -> rag.retrieval 混合召回（未实现）
  -> rag.rerank 精排（未实现）
  -> rag.answer 上下文组装与回答（未实现）
  -> rag.evaluation 效果评测（未实现）
```

ingestion 是导出文件格式与后续 RAG 算法之间的边界，processing 先把多个出现位置收敛成不重复的规范文档，再把一整篇 Markdown 识别成章节和原始结构块。代码没有为了这些纯 Java 操作硬建 `Service/Impl`：`RagSnapshotReader` 负责读取，`RagDocumentCanonicalizer` 负责规范化和精确去重，`RagMarkdownSegmenter` 负责结构解析，`rag.domain` 单独保存数据契约。后续最终切块只需要接收结构化文档，不需要再次理解 exported、重复来源或 Markdown 语法。

## 2. 当前范围

Task 1 实现只读 ingestion：

- 输入是包含多个知识库目录的 `exported` 根目录。
- 每个知识库目录的物理名称是稳定的 `workspaceKey`；报告里的 `workspaceName` 是展示名称。
- 同时存在物理 `README.md` 和 `manifest.json` 的目录才会成为有效文档。
- 正文按 UTF-8 读取，并对原始 UTF-8 字节计算 SHA-256。
- `references` 下的每次引用都保留为独立文档出现位置，并记录直接父文档和引用深度。
- `_export-report.json` 中的 `failedDocuments` 转换为结构化的源覆盖缺口。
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

当前明确不负责：token 数量、最大块长度、overlap、超长块拆分、进一步清洗、模糊或语义去重、Lucene、Embedding、向量检索、数据库状态、增量索引、HTTP 接口、Spring Bean 配置、权限、OCR、图片理解和回答生成。因为当前都是直接调用的纯 Java 能力，也没有 Controller，所以没有创建 service 接口、Impl 包或 HTTP 结果包装。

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

`RagSourceDocument`、`RagSourceCoverageFailure`、`RagSnapshotIssue` 和 `RagSnapshotScanResult` 位于 `rag/domain/internal`；问题枚举位于 `rag/domain/enums`。这些对象只表达 RAG 读取结果，不包含文件遍历方法。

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

### 4.2 `RagSourceCoverageFailure`

`_export-report.json` 的每个 `failedDocuments` 条目会转换为一个覆盖缺口，保存知识库、UUID、文档名、原始路径和导出错误码。它不是扫描器自身的错误，而是告诉后续系统：“源知识库中存在这篇文档，但当前快照没有可检索正文。”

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

一次扫描返回三组不可修改列表：`documents`、`coverageFailures` 和 `issues`。三组结果都按知识库与路径确定性排序，因此同一快照重复扫描不会因为文件系统枚举顺序不同而改变后续索引输入顺序。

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
4. 先读取报告，确定 `workspaceName` 并收集源覆盖失败。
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

## 6. 失败边界与容量

整次扫描必须失败的情况只有输入边界无法信任或无法开始遍历，例如根目录无效、无法列出知识库，或者发现超过 100,000 个候选文档出现位置。它们统一使用 `common.exception.BusinessException`，分别携带 `RAG_SNAPSHOT_ROOT_INVALID`、`RAG_SNAPSHOT_SCAN_FAILED` 或 `RAG_SNAPSHOT_LIMIT_EXCEEDED`。单个目录项不可读、单篇内容损坏、单份 report 损坏和符号链接属于局部问题，记录 RAG 自己的 issue 后继续。

当前限制是每篇 `README.md` 最大 2 MiB、每次最多 100,000 个出现位置。首版每次执行全量扫描、全量内存规范化和 AST 结构解析，没有文件时间戳缓存、数据库增量状态或流式分批处理。结构结果会同时引用规范文档并保存章节/块原文，峰值内存随正文和 AST 节点数量增长。用户当前每个知识库约 300 到 1,000 篇文档，真实 378 篇规范文档已验证；若未来规模明显增长，再根据生产内存基线设计分批或增量处理。

## 7. 自动化与人工验证

单元测试 `RagSnapshotReaderTests` 覆盖：

- 多知识库读取、稳定排序和相同内容不去重。
- 一级、二级引用的直接父 UUID 与深度。
- manifest warnings、SHA-256 和绝对源目录。
- 导出失败报告转换。
- 不完整文档、坏 manifest、超大 Markdown 的失败隔离。
- 父文档损坏时仍保留可读引用。
- 跳过 `assets` 与 `attachments`。
- 无效根目录整次失败。

`RagSnapshotRealCorpusSmokeTests` 默认跳过，传入 `rag.snapshot.root` 才读取真实快照。2026-08-11 对 `C:\Users\Administrator\Desktop\output\exported` 的只读结果为：459 个文档出现位置、20 条源覆盖失败、0 条扫描 issue。

`RagDocumentCanonicalizerTests` 的 13 个测试覆盖：空输入；BOM 与三种换行；Markdown 结构和尾随空格原样保留；相同或不同 UUID 的精确内容合并；相似内容不合并；主来源排序；输入顺序不影响结果；来源去重；集合不可修改；空输入元素拒绝。`RagCanonicalizationRealCorpusSmokeTests` 使用同一个 `rag.snapshot.root`，2026-08-12 的真实结果为 459 个输入出现位置、378 个规范文档、81 个重复出现位置、459 个保留来源。

`RagMarkdownSegmenterTests` 的 10 个测试覆盖：标题前正文；ATX 和 Setext 标题路径；不规则标题级别回退；代码块里的伪标题；表格与围栏代码保持完整；列表、引用、HTML、缩进代码和分隔线分类；无标题和空文档；稳定输出；不可变集合；空值拒绝。每个用例都检查章节拼回文档、块拼回章节，并检查字符区间连续且等于原文切片。

`RagMarkdownSegmentationRealCorpusSmokeTests` 默认跳过，传入 `rag.snapshot.root` 才串联 Task 1、2、3。2026-08-12 对真实快照的结果为：378 篇规范文档全部解析成功，得到 3,398 个章节和 21,899 个原始结构块；每篇文档都通过逐字符无损断言。

人工验证可以在 JShell、后续调用服务或测试中创建扫描器，检查三个结果列表。预期顶层文档 `reference=false`，引用文档具有直接父 UUID；失败时先按 issue 的知识库和相对路径检查 `README.md`、`manifest.json` 或 `_export-report.json`。扫描只读，不需要清理或恢复数据。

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
- 方案取舍：采用成熟 flexmark AST 和表格扩展，不用正则手写 Markdown 语法。没有在本 Task 引入模型 tokenizer，因为 Embedding 模型尚未确定；把“理解结构”和“控制 token 尺寸”分开，后续换模型不需要重写解析器。
- 关键实现：`rag/component/RagMarkdownSegmenter` 提供单一 `segment` 方法；`rag/domain/internal` 保存结构结果；`rag/domain/enums/RagMarkdownBlockType` 保存块类型。没有新增 Service/Impl、Controller、Spring Bean、配置或数据库。
- 数据流：`RagCanonicalizationResult.documents()` 进入解析器；每篇正文由 flexmark 建立 AST；标题形成章节边界与标题栈；顶层 AST 节点形成块；间隙形成 `BLANK_LINES/OTHER`；最终返回 `RagSegmentationResult`。
- 无损与稳定性：章节和块只用原文字符区间切片，不重新渲染。测试要求区间从 0 连续覆盖到全文末尾、互不重叠；输入顺序变化不影响文档顺序和稳定 ID。
- 异常与边界：空输入合法；空文档保留一个空章节；输入列表或元素为空立即拒绝。flexmark 对合法字符串提供 AST，未识别内容通过字符间隙保留，不会静默删除。
- 自动化证据：规则测试 10/10 通过；Task 1→2→3 真实链路 32 个测试通过，其中 378 篇文档解析为 3,398 个章节、21,899 个块且正文零丢失；完整 `mvn test` 共 221 个测试，217 通过、0 失败、0 错误、4 个条件 smoke 跳过。
- 兼容性与限制：新增 flexmark 0.64.8 及表格扩展；没有修改 Task 1/2 契约、exported、配置、数据库或其他业务模块。当前结果不是最终检索 chunk，结构块仍可能超过未来模型的 token 上限。
- 人工验证：设置 `-Drag.snapshot.root=<exported 根目录>` 运行 `RagMarkdownSegmenterTests,RagMarkdownSegmentationRealCorpusSmokeTests`；预期 378/3398/21899 且 `BUILD SUCCESS`。可在 Debug 中抽查 `headingPath`、块类型和字符区间；测试只读快照，无需清理。
- 后续边界：Task 3 已经用户验收。token 计算、尺寸控制、overlap 和超长结构拆分必须作为新的小 Task 单独规划并审批。

# DingTalk Manual Markdown Export Design

## Purpose

Build the first usable DingTalk document ingestion module for the data platform.

The first milestone is a manually triggered export flow: a caller provides a DingTalk wiki path and a local output directory, and the backend exports all matching DingTalk documents once into local `Markdown + assets` files.

This spec intentionally does not include scheduled synchronization, search APIs, vector indexing, or a management UI. Those belong to later modules after this export path is reliable.

## User Goal

The caller should be able to:

1. Submit one manual export request.
2. Specify one DingTalk wiki path to export.
3. Specify the local directory where exported files should be written.
4. Query the export job status.
5. Inspect the generated local Markdown files, assets, and manifests after completion.

## Recommended Approach

Use an asynchronous export job.

The controller creates a job and returns `jobId` immediately. A background service resolves the DingTalk path, collects documents, submits DingTalk DOCX export tasks, downloads DOCX files, converts them to Markdown, and writes the result to the requested local directory.

This is recommended because DingTalk document export is a multi-step remote workflow with pagination, export submission, polling, downloading, and conversion. Keeping the HTTP request open until all documents finish would be fragile.

## Alternatives Considered

### Synchronous API

The API blocks until all documents are exported.

Trade-off: simpler first implementation, but risky for large folders, remote retries, and API timeouts. Not recommended.

### Async Job With ZIP Download

The API writes a zip package and exposes a download endpoint.

Trade-off: useful for browser downloads, but the current goal is explicitly local export to a caller-specified directory. ZIP packaging can be added later.

### Async Job Writing To Local Directory

The API writes the final expanded Markdown directory directly to the requested path.

Trade-off: requires careful path validation, but best matches the current goal. This is the selected approach.

## Scope

In scope:

- Manual trigger API.
- DingTalk app credential based access token retrieval.
- DingTalk wiki path parsing.
- DingTalk wiki workspace lookup from the first path segment.
- Folder path resolution from the remaining path segments.
- Recursive or direct child document collection.
- DingTalk DOCX export submission and polling.
- DOCX download.
- DOCX to `README.md + assets/` conversion.
- Local directory output under a caller-provided path.
- Job status persistence in MySQL.
- Per-document export records and failure reasons.
- Basic retry and timeout handling for DingTalk export polling.
- Tests for path resolution, status transitions, local output, conversion, and failure handling.

Out of scope:

- Scheduled synchronization.
- Incremental change detection.
- Search API.
- Vector database or RAG.
- Frontend page.
- Multi-tenant permission model beyond DingTalk `operatorId`.
- Editing or writing DingTalk documents.
- Deleting local exported files.

## System Flow

```mermaid
flowchart TD
    A["Caller"] --> B["Manual export API"]
    B --> C["Export job service"]
    C --> D["Job repository"]
    C --> E["DingTalk auth client"]
    E --> F["DingTalk OpenAPI"]

    C --> Q["Wiki path parser"]
    Q --> G["Wiki path resolver"]
    G --> F
    G --> H["Document collector"]
    H --> F

    H --> I["Document export worker"]
    I --> J["DOCX export client"]
    J --> F
    I --> K["DOCX downloader"]
    K --> F

    K --> L["DOCX to Markdown converter"]
    L --> M["Local output writer"]
    M --> N["Caller-specified output directory"]

    I --> O["Document export repository"]
    L --> O
    M --> O
    C --> P["Job status API"]
    A --> P
```

## Small Modules

### Manual Export API

Responsibilities:

- Validate request fields.
- Create an export job.
- Return `jobId` and initial status.
- Expose job status query.

It should not call DingTalk directly and should not perform conversion logic.

### Export Job Service

Responsibilities:

- Own the full job lifecycle.
- Move job status through `PENDING`, `RUNNING`, `SUCCESS`, `PARTIAL_SUCCESS`, or `FAILED`.
- Coordinate path resolution, document collection, export workers, and local output.
- Record aggregate counts.

### DingTalk Auth Client

Responsibilities:

- Read `appKey` and `appSecret` from server-side configuration or environment variables.
- Fetch DingTalk `accessToken`.
- Cache token until near expiration.
- Surface auth failures as `DINGTALK_AUTH_FAILED`.

### Wiki Path Parser

Responsibilities:

- Accept a full DingTalk wiki path string.
- Normalize separators.
- Split the first segment as `workspaceName`.
- Split the remaining segments as `folderPath`.
- Reject empty, ambiguous, or traversal-like path input.

Example:

```text
软件部_AI应用/AI应用/06_项目管理/AI代码审查平台/版本资料/V1.4
```

is parsed as:

```text
workspaceName = 软件部_AI应用
folderPath = AI应用 / 06_项目管理 / AI代码审查平台 / 版本资料 / V1.4
```

### Wiki Path Resolver

Responsibilities:

- List DingTalk wiki workspaces using `operatorId`.
- Match by `workspaceName`.
- Resolve `folderPath` segment by segment from `rootNodeId`.
- Return the target folder node.

If `folderPath` is empty, the target node is the workspace root.

### Document Collector

Responsibilities:

- List child nodes under the target folder.
- Handle `nextToken` pagination.
- Collect document nodes.
- Recurse into child folders only when `includeSubfolders` is true.
- Preserve the relative path for local output.

### Document Export Worker

Responsibilities:

- Submit one DingTalk DOCX export task per collected document.
- Poll task status until success, failure, or timeout.
- Download the DOCX file.
- Limit concurrent exports. Default concurrency is `3`.
- Record per-document status.

### DOCX To Markdown Converter

Responsibilities:

- Convert each downloaded DOCX to one local document folder.
- Generate `README.md`.
- Extract images to `assets/`.
- Rewrite image references to local relative paths such as `assets/image-01.png`.
- Generate per-document `manifest.json`.

The first implementation may support common paragraphs, headings, tables, and images. Unsupported DOCX structures should degrade to readable text where possible and be recorded in the manifest warnings.

### Local Output Writer

Responsibilities:

- Validate the requested output directory.
- Create a deterministic directory tree matching the DingTalk wiki path.
- Sanitize folder and document names before writing.
- Prevent path traversal.
- Write `README.md`, `assets/`, per-document `manifest.json`, and a global `manifest.json`.

## API Contract

### Create Manual Export Job

```http
POST /api/dingtalk/markdown-exports
```

Request:

```json
{
  "operatorId": "IiSY5Biig631eySFZxh6EmLAiEiE",
  "wikiPath": "软件部_AI应用/AI应用/06_项目管理/AI代码审查平台/版本资料/V1.4",
  "includeSubfolders": true,
  "outputDirectory": "E:/exports/dingtalk"
}
```

Rules:

- `operatorId` is required.
- `wikiPath` is required.
- The first `wikiPath` segment is treated as the DingTalk workspace name.
- The remaining `wikiPath` segments are treated as the folder path inside the workspace.
- A one-segment `wikiPath` means exporting the whole workspace.
- `includeSubfolders` defaults to `true`.
- `outputDirectory` is required and must be a local filesystem path accessible by the backend process.

Response:

```json
{
  "jobId": "exp_20260728_001",
  "status": "PENDING"
}
```

### Query Job Status

```http
GET /api/dingtalk/markdown-exports/{jobId}
```

Response:

```json
{
  "jobId": "exp_20260728_001",
  "status": "SUCCESS",
  "wikiPath": "软件部_AI应用/AI应用/06_项目管理/AI代码审查平台/版本资料/V1.4",
  "workspaceName": "软件部_AI应用",
  "folderPath": ["AI应用", "06_项目管理", "AI代码审查平台", "版本资料", "V1.4"],
  "outputDirectory": "E:/exports/dingtalk/exp_20260728_001",
  "totalDocs": 3,
  "exportedDocs": 3,
  "failedDocs": 0,
  "startedAt": "2026-07-28T15:00:00+08:00",
  "finishedAt": "2026-07-28T15:01:30+08:00",
  "message": "Export completed"
}
```

## Status Model

```text
PENDING          Job has been created but not started.
RUNNING          Job is resolving paths, exporting documents, converting, or writing files.
SUCCESS          All documents exported and converted successfully.
PARTIAL_SUCCESS  At least one document succeeded and at least one document failed.
FAILED           No document was exported, or the job failed before document processing could start.
```

## Local Output Structure

For request:

```text
workspaceName = 软件部_AI应用
folderPath = AI应用 / 06_项目管理 / AI代码审查平台 / 版本资料 / V1.4
outputDirectory = E:/exports/dingtalk
```

Output:

```text
E:/exports/dingtalk/
  exp_20260728_001/
    软件部_AI应用/
      AI应用/
        06_项目管理/
          AI代码审查平台/
            版本资料/
              V1.4/
                manifest.json
                文档A/
                  README.md
                  manifest.json
                  assets/
                    image-01.png
                文档B/
                  README.md
                  manifest.json
                  assets/
```

If a name contains invalid path characters, the writer replaces them with safe characters and records the original DingTalk name in the manifest.

## Persistence

Use MySQL and Flyway migrations for durable job tracking.

Minimum tables:

### dingtalk_export_job

Stores one manual export job.

Key fields:

- `job_id`
- `operator_id`
- `wiki_path`
- `workspace_name`
- `folder_path_json`
- `include_subfolders`
- `output_directory`
- `status`
- `total_docs`
- `exported_docs`
- `failed_docs`
- `message`
- `started_at`
- `finished_at`
- `created_at`
- `updated_at`

### dingtalk_export_document

Stores one row per collected document.

Key fields:

- `id`
- `job_id`
- `dentry_uuid`
- `doc_name`
- `source_path_json`
- `local_path`
- `status`
- `dingtalk_task_id`
- `error_code`
- `error_message`
- `created_at`
- `updated_at`

## Error Handling

Use the existing global exception pattern and add module-specific error codes.

Expected error codes:

```text
DINGTALK_AUTH_FAILED
DINGTALK_WORKSPACE_NOT_FOUND
DINGTALK_NODE_NOT_FOUND
DINGTALK_PERMISSION_DENIED
DINGTALK_EXPORT_FAILED
DINGTALK_EXPORT_TIMEOUT
DINGTALK_DOWNLOAD_FAILED
DOCX_CONVERT_FAILED
LOCAL_OUTPUT_PATH_INVALID
LOCAL_OUTPUT_WRITE_FAILED
EXPORT_JOB_NOT_FOUND
```

Job-level failures before document collection should mark the job `FAILED`.

Single-document failures after collection should not stop the whole job. The failed document should be recorded, and the final job status should become `PARTIAL_SUCCESS` if at least one document succeeds.

## Configuration

Add configuration keys through environment variables and `application.yml` defaults:

```text
DINGTALK_APP_KEY
DINGTALK_APP_SECRET
DINGTALK_EXPORT_CONCURRENCY=3
DINGTALK_EXPORT_POLL_INTERVAL_SECONDS=2
DINGTALK_EXPORT_POLL_TIMEOUT_SECONDS=300
DINGTALK_TEMP_DIRECTORY
```

Secrets must never be accepted from API request bodies.

## Security And Path Safety

- `outputDirectory` must be normalized before use.
- Relative traversal such as `../` must be rejected.
- Document and folder names must be sanitized before writing.
- The backend process must only write under the normalized requested output directory.
- Existing files should not be overwritten silently. If a target job output directory already exists, create a unique job subdirectory or fail with a clear error. The first implementation should create a unique job subdirectory under `outputDirectory`.

## Testing Plan

Unit tests:

- Request validation.
- Wiki path parsing.
- Workspace matching.
- Folder path segment resolution.
- Pagination handling for workspace and node lists.
- Recursive and non-recursive document collection.
- Status transition rules.
- Path sanitization.
- DOCX image extraction and local Markdown image rewriting.

Integration-style tests with mocked DingTalk client:

- Full successful export of a folder with multiple documents.
- One-segment `wikiPath` exports the workspace root.
- `includeSubfolders=false` only exports direct child documents.
- Missing workspace returns `DINGTALK_WORKSPACE_NOT_FOUND`.
- Missing folder segment returns `DINGTALK_NODE_NOT_FOUND`.
- One document export failure produces `PARTIAL_SUCCESS`.
- DOCX conversion failure records the document failure.
- Invalid output path fails the job clearly.

Manual acceptance:

- Submit a manual export request for a real DingTalk wiki path.
- Confirm generated local directory exists.
- Confirm every successful document has `README.md`.
- Confirm images are local under `assets/`.
- Confirm no Markdown image points to DingTalk `/core/api/resources/img/...`.
- Confirm global and per-document manifests explain success and failure outcomes.

## Implementation Notes For This Project

Follow the existing SpringMVC package convention:

```text
controller
service
service.impl
mapper
entity
dto
vo
enums
util
config
```

Use MyBatis mappers for persistence and Flyway for schema migrations.

Use a dedicated DingTalk client abstraction so service tests can mock remote API behavior without real DingTalk calls.

Keep DOCX conversion behind an interface so the converter can be improved later without changing the export orchestration.

## Open Decisions

The spec chooses these defaults so implementation can start:

- Export jobs are asynchronous.
- Output is expanded local Markdown directories, not zip.
- A unique job subdirectory is created under the caller-provided `outputDirectory`.
- DOCX is the only source export format.
- Default document export concurrency is `3`.

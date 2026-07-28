# Data Platform Wiki Sync Design

## Overview

Build a server-side document sync and tag query service for DingTalk wiki documents. The service periodically pulls DingTalk documents to the server, converts them to Markdown with local assets, stores metadata in MySQL, and exposes APIs that return documents by tags.

The first phase intentionally excludes RAG, vector search, full-text search, a formal admin UI, object storage, and complex permissions.

## Goals

- Sync DingTalk wiki documents into server-local durable files.
- Store document metadata, file paths, tags, sync jobs, and sync logs in MySQL.
- Generate automatic tags from DingTalk workspace and folder paths.
- Allow manual tags to be added or changed through backend APIs.
- Preserve manual tags when a document is synchronized again.
- Expose APIs that let other services query documents by tags and fetch document content.

## Non-Goals

- No RAG in phase one.
- No vector database in phase one.
- No formal frontend admin UI in the first implementation step.
- No object storage in phase one.
- No microservice split in phase one.
- No complex document-level permission system in phase one.

## Recommended Tech Stack

- Java 21
- Spring Boot
- Spring Web
- MyBatis
- MySQL 8
- Flyway
- Spring Scheduler for phase-one scheduled jobs
- Apache Maven 3.9.x
- Docker Compose for local MySQL and future service deployment
- Vue 3, Vite, TypeScript, and Element Plus for the later admin UI

## Architecture

The backend is a modular monolith. Each module has a focused boundary and communicates through Java services and DTOs.

```text
DingTalk Connector
 -> Sync Engine
 -> Document Converter
 -> Document Store
 -> Wiki Index
 -> Wiki API
```

### DingTalk Connector

Handles DingTalk access token acquisition, wiki workspace lookup, node traversal, DOCX export task submission, export polling, and file download.

### Sync Engine

Coordinates manual and scheduled sync jobs. It records job status, limits concurrent document exports, continues after single-document failures, and marks the overall job as `PARTIAL_SUCCESS` when some documents fail.

### Document Converter

Converts DOCX files to `README.md` and local `assets/`. Markdown image references must point to local `assets/` paths.

### Document Store

Writes document files to a stable server directory. The default root is configurable and should be suitable for a mounted volume, such as `/data/wiki-docs`.

### Wiki Index

Stores document records, file paths, tags, tag relationships, sync jobs, and sync logs in MySQL.

### Wiki API

Provides external APIs for tag listing, document querying, document details, content retrieval, and manual tag maintenance.

## Data Flow

```text
Scheduled job or API call
 -> Create wiki_sync_job
 -> Load DingTalk workspace and nodes
 -> Collect document nodes
 -> Export and download DOCX
 -> Convert DOCX to Markdown + assets
 -> Write files through Document Store
 -> Upsert wiki_document and wiki_document_file
 -> Refresh AUTO tags from DingTalk path
 -> Keep MANUAL tags unchanged
 -> Record sync logs
 -> Finish job as SUCCESS, PARTIAL_SUCCESS, or FAILED
```

## Tag Rules

Tags have two sources:

```text
AUTO    Generated from DingTalk workspace and folder path
MANUAL  Maintained by API users
```

Automatic tags are regenerated during each successful document sync. Manual tags are never removed by the sync process.

For a path like:

```text
软件部_AI应用 / AI应用 / 06_项目管理 / AI代码审查平台 / 版本资料 / V1.4
```

The generated tags include:

```text
软件部_AI应用
AI应用
项目管理
AI代码审查平台
版本资料
V1.4
```

Numeric prefixes such as `06_` may be normalized away when creating tags, while the original DingTalk path remains unchanged in document metadata.

## API Surface

```http
POST /api/sync/dingtalk/wiki/run
GET  /api/sync/jobs/{jobId}

GET  /api/wiki/tags
GET  /api/wiki/docs?tags=AI应用,项目管理
GET  /api/wiki/docs/{docId}
GET  /api/wiki/docs/{docId}/content
PUT  /api/wiki/docs/{docId}/tags
```

`GET /api/wiki/docs` returns documents matching any requested tag in phase one. Later versions may add `matchMode=all`.

## Database Tables

### wiki_document

Stores DingTalk document identity, title, workspace, DingTalk path, status, and timestamps.

### wiki_document_file

Stores local DOCX path, Markdown path, assets directory, file hash, and conversion status.

### wiki_tag

Stores unique tag names and basic metadata.

### wiki_document_tag

Stores document-to-tag relationships and the tag source: `AUTO` or `MANUAL`.

### wiki_sync_job

Stores sync job status, trigger type, target workspace and path, counters, start time, finish time, and summary.

### wiki_sync_log

Stores job-level and document-level sync logs, including failures from DingTalk API calls, DOCX export, download, conversion, file writing, and database updates.

## Error Handling

Single document failure must not stop the entire sync job. The failed document is logged in `wiki_sync_log`, and the job continues with remaining documents.

Job status values:

```text
PENDING
RUNNING
SUCCESS
PARTIAL_SUCCESS
FAILED
```

External APIs return stable error codes and human-readable messages. Phase one should include at least:

```text
DINGTALK_AUTH_FAILED
DINGTALK_WORKSPACE_NOT_FOUND
DINGTALK_NODE_NOT_FOUND
DINGTALK_PERMISSION_DENIED
DINGTALK_EXPORT_FAILED
DOCX_CONVERT_FAILED
DOCUMENT_NOT_FOUND
TAG_VALIDATION_FAILED
```

## Testing Strategy

Unit tests cover tag generation, manual tag preservation, path normalization, file path sanitization, and sync status calculation.

Integration tests cover API request validation, document query by tag, manual tag replacement, job status lookup, and database migrations.

DingTalk API calls should be tested through connector interfaces with fakes or mocks in phase one, not by calling the live DingTalk API in automated tests.

## Future Extensions

Admin UI can be added on top of the existing Wiki API. The first admin pages should cover sync jobs, document lists, tag editing, document preview, and failure logs.

RAG can be added later by reading Markdown content from Document Store and attaching embeddings to `wiki_document` metadata. Existing tags should become metadata filters for retrieval.

Object storage can be introduced by replacing the Document Store implementation with MinIO or OSS while keeping the database schema mostly stable.

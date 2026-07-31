# Document Delivery Module Design

## Goal

Build a Document Delivery module that lets an external caller provide a document directory path and receive the corresponding exported documents as a downloadable package.

The first version supports DingTalk Wiki paths only, but the public API and internal module boundaries should not be tightly coupled to DingTalk. Future modules such as Wiki classification, document indexing, and RAG ingestion should be able to reuse the same document source, catalog, and delivery boundaries.

## First Version Scope

In scope:

- Create a document delivery task from a source path.
- Resolve and validate the source path.
- Reuse the existing DingTalk Markdown export module to ensure documents are available locally.
- Package successful local document exports into a zip file.
- Query delivery task status.
- Download the generated zip file.
- Persist delivery task status and package metadata.

Out of scope:

- Wiki classification.
- RAG chunking, embedding, retrieval, or indexing.
- Full-text search.
- User-facing frontend pages.
- Permission and tenant isolation.
- Scheduled package cleanup. The table should reserve expiration fields, but automatic cleanup can be implemented later.

## Public API

### Create Delivery Task

```http
POST /api/document-deliveries
```

Request body:

```json
{
  "path": "知识库名称/目录A/目录B",
  "includeSubfolders": true,
  "refreshPolicy": "REFRESH_IF_STALE"
}
```

Fields:

- `path`: required. The source directory path entered by the caller. In v1 this is a DingTalk Wiki path.
- `includeSubfolders`: optional, default `true`. Whether to include nested folders.
- `refreshPolicy`: optional, default `REFRESH_IF_STALE`. Controls how local exported files are reused or refreshed.

Supported refresh policies:

- `USE_CACHE`: use existing local files only. Do not trigger a remote export.
- `REFRESH_IF_STALE`: refresh documents when remote metadata changed or local files are missing.
- `FORCE_REFRESH`: force a new export before packaging.

Response:

```json
{
  "deliveryId": "del_20260731143000_ab12cd",
  "status": "PENDING",
  "path": "知识库名称/目录A/目录B",
  "sourceType": "DINGTALK_WIKI",
  "downloadUrl": null,
  "message": "Document delivery task created."
}
```

### Query Delivery Task

```http
GET /api/document-deliveries/{deliveryId}
```

Response:

```json
{
  "deliveryId": "del_20260731143000_ab12cd",
  "status": "SUCCESS",
  "path": "知识库名称/目录A/目录B",
  "sourceType": "DINGTALK_WIKI",
  "exportJobId": "exp_20260731143001_ab12cd",
  "packagePath": "E:/exports/dingtalk/.packages/del_20260731143000_ab12cd.zip",
  "packageSizeBytes": 10485760,
  "downloadUrl": "/api/document-deliveries/del_20260731143000_ab12cd/download",
  "totalDocs": 20,
  "exportedDocs": 18,
  "failedDocs": 2,
  "message": "Package generated with 18 successful documents and 2 failed documents."
}
```

### Download Delivery Package

```http
GET /api/document-deliveries/{deliveryId}/download
```

Success response:

```text
Content-Type: application/zip
Content-Disposition: attachment; filename="del_20260731143000_ab12cd.zip"
```

If the package is not ready:

```json
{
  "code": "DOCUMENT_DELIVERY_NOT_READY",
  "message": "Document delivery package is not ready."
}
```

## Status Model

Delivery job statuses:

- `PENDING`: task has been created.
- `RESOLVING`: source path is being parsed and validated.
- `EXPORTING`: documents are being exported or refreshed.
- `PACKAGING`: local document files are being zipped.
- `SUCCESS`: package is ready for download.
- `FAILED`: task failed.
- `EXPIRED`: package is expired. V1 reserves this state but does not need automatic cleanup.

Status transitions:

```text
PENDING -> RESOLVING -> EXPORTING -> PACKAGING -> SUCCESS
                         |           |            |
                         v           v            v
                       FAILED      FAILED       FAILED

SUCCESS -> EXPIRED
```

## Module Structure

Add a new package:

```text
com.example.dataplatform.documentdelivery
```

Suggested structure:

```text
controller
  DocumentDeliveryController

service
  DocumentDeliveryService
  DocumentPathResolveService
  DocumentPackageService

service.impl
  DocumentDeliveryServiceImpl
  DingtalkWikiDocumentPathResolveService
  ZipDocumentPackageService

domain.dto
  DocumentDeliveryCreateRequest

domain.vo
  DocumentDeliveryCreateResponse
  DocumentDeliveryJobResponse

domain.entity
  DocumentDeliveryJob

domain.enums
  DocumentDeliveryStatus
  DocumentSourceType
  DocumentRefreshPolicy

mapper
  DocumentDeliveryJobMapper
```

## Responsibilities

### DocumentDeliveryController

Owns the HTTP boundary.

It should:

- Validate request DTOs.
- Call `DocumentDeliveryService`.
- Return create, query, and download responses.

It should not:

- Call DingTalk APIs directly.
- Read local files directly except through a service-provided download result.
- Contain packaging logic.

### DocumentDeliveryService

Owns the delivery workflow.

It should:

- Generate `deliveryId`.
- Persist `document_delivery_job`.
- Start asynchronous delivery execution.
- Move the delivery job through resolving, exporting, packaging, success, and failed states.
- Expose query and download operations.

### DocumentPathResolveService

Owns source path resolution.

In v1 the implementation is `DingtalkWikiDocumentPathResolveService`, which should reuse:

- `WikiPathParser`
- `DingtalkWikiPathResolver`

It should return a resolved source object containing:

- `sourceType`
- `workspaceName`
- `folderPath`
- DingTalk folder node identity
- normalized path

### DingtalkMarkdownExportService

The delivery module should reuse the existing DingTalk export module instead of duplicating export logic.

It remains responsible for:

- collecting DingTalk documents,
- deciding whether documents need export,
- downloading and writing files locally,
- maintaining `dingtalk_export_job`,
- maintaining `dingtalk_export_document`,
- maintaining `dingtalk_document_sync_state`.

### DocumentPackageService

Owns package generation.

It should:

- Query successful or skipped exported documents for an export job.
- Collect each document's `localPath`.
- Verify paths exist before packaging.
- Generate one zip under a package directory such as:

```text
<outputDirectory>/.packages/<deliveryId>.zip
```

- Preserve relative paths inside the zip.
- Add a failure report when some documents failed.
- Return package path and size.

## Persistence

Add a Flyway migration for:

```sql
CREATE TABLE document_delivery_job (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    delivery_id VARCHAR(64) NOT NULL UNIQUE,
    source_type VARCHAR(64) NOT NULL,
    source_path VARCHAR(1024) NOT NULL,
    include_subfolders BOOLEAN NOT NULL DEFAULT TRUE,
    refresh_policy VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    export_job_id VARCHAR(64),
    package_path VARCHAR(1024),
    package_size_bytes BIGINT,
    total_docs INT NOT NULL DEFAULT 0,
    exported_docs INT NOT NULL DEFAULT 0,
    failed_docs INT NOT NULL DEFAULT 0,
    message VARCHAR(1024),
    error_code VARCHAR(128),
    error_message VARCHAR(1024),
    started_at DATETIME,
    finished_at DATETIME,
    expires_at DATETIME,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL
);

CREATE INDEX idx_document_delivery_status ON document_delivery_job (status);
CREATE INDEX idx_document_delivery_created_at ON document_delivery_job (created_at);
CREATE INDEX idx_document_delivery_export_job ON document_delivery_job (export_job_id);
```

## Execution Flow

1. External caller sends `POST /api/document-deliveries`.
2. The controller validates the request.
3. `DocumentDeliveryService` creates a `document_delivery_job` row with status `PENDING`.
4. The service starts an asynchronous workflow.
5. The workflow changes status to `RESOLVING`.
6. The path resolver validates the source path and confirms that the DingTalk Wiki folder exists.
7. The workflow changes status to `EXPORTING`.
8. The workflow calls the existing DingTalk export service.
9. The workflow waits for the export job to reach `SUCCESS`, `PARTIAL_SUCCESS`, or `FAILED`.
10. If there are no successful or skipped documents with local files, the delivery job becomes `FAILED`.
11. If there are packageable documents, the workflow changes status to `PACKAGING`.
12. The package service creates the zip file.
13. The delivery job is updated with `packagePath`, `packageSizeBytes`, document counts, and status `SUCCESS`.
14. External caller downloads the zip through `GET /api/document-deliveries/{deliveryId}/download`.

## Packaging Rules

Package these document statuses:

- `SUCCESS`: documents exported in the current job.
- `SKIPPED`: documents that were unchanged and already available locally.

Do not package:

- `FAILED`
- `PENDING`
- `RUNNING`

If some documents failed, include a generated report in the zip:

```text
_failed-documents.json
```

Report shape:

```json
{
  "failedDocuments": [
    {
      "docName": "文档A",
      "sourcePath": ["目录A", "文档A"],
      "errorCode": "DINGTALK_EXPORT_TIMEOUT",
      "errorMessage": "Export timed out."
    }
  ]
}
```

If all documents failed, do not create a zip. Mark the delivery job as `FAILED`.

## Refresh Policy Behavior

### USE_CACHE

Use local files already recorded in sync/export state.

If no usable local files exist, fail with:

```text
DOCUMENT_DELIVERY_CACHE_MISSING
```

### REFRESH_IF_STALE

Use the existing export module's incremental behavior.

Documents that are unchanged and present locally should become `SKIPPED`.
Documents that are changed or missing locally should be exported.

### FORCE_REFRESH

Force the export module to re-export documents even if sync state says they are unchanged.

If the current DingTalk export service does not yet support this behavior, v1 may accept the enum but return:

```text
DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED
```

or defer `FORCE_REFRESH` implementation to a later plan. The API should keep the enum for forward compatibility.

## Error Codes

Add delivery-specific error codes:

- `DOCUMENT_DELIVERY_PATH_NOT_FOUND`
- `DOCUMENT_DELIVERY_CACHE_MISSING`
- `DOCUMENT_DELIVERY_EXPORT_FAILED`
- `DOCUMENT_DELIVERY_PACKAGE_FAILED`
- `DOCUMENT_DELIVERY_NOT_READY`
- `DOCUMENT_DELIVERY_PACKAGE_NOT_FOUND`
- `DOCUMENT_DELIVERY_EXPIRED`
- `DOCUMENT_DELIVERY_INVALID_STATUS`
- `DOCUMENT_DELIVERY_REFRESH_POLICY_UNSUPPORTED`

## Design Decisions

### Use asynchronous delivery

Directory delivery can involve path resolution, remote export, local file IO, and zip generation. A synchronous HTTP response can time out for large directories. V1 should follow the existing asynchronous export style.

### Keep delivery separate from DingTalk export

The existing DingTalk module owns synchronization and local export. Document Delivery owns external-facing packaging and download. This keeps future source types and RAG ingestion from depending directly on DingTalk-specific controllers.

### Keep the public API generic

Use:

```http
/api/document-deliveries
```

instead of:

```http
/api/dingtalk/document-packages
```

The request can default to DingTalk Wiki internally in v1, while the module remains open to future document sources.

## Acceptance Criteria

- A valid DingTalk Wiki directory path can create a delivery task.
- The delivery task eventually reaches `SUCCESS` when at least one document is packageable.
- The generated zip contains the exported directory files for successful and skipped documents.
- The download endpoint streams the zip file with `application/zip`.
- A missing source path fails with a clear business error.
- A package request made before success returns `DOCUMENT_DELIVERY_NOT_READY`.
- Partial export failures do not block delivery when at least one document is successful or skipped.
- Full export failure marks delivery as `FAILED`.
- Query response includes delivery id, status, source path, source type, export job id, document counts, package path, package size, and download URL.
- Existing `/api/dingtalk/markdown-exports` behavior remains unchanged.

## Testing Plan

Add focused tests for:

- Request validation.
- Controller create/query/download behavior.
- Path-not-found handling.
- Delivery status transitions.
- Export job success, partial success, and full failure handling.
- Packaging `SUCCESS` and `SKIPPED` documents.
- Failed document report generation.
- Download before ready.
- Download when package path is missing.
- Mapper and Flyway migration coverage.

Run:

```powershell
E:\Maven\apache-maven-3.8.6\bin\mvn.cmd test
```

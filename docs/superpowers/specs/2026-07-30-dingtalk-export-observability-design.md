# DingTalk Export Observability Design

## Goal

Add useful console logging for the DingTalk Markdown export module so failures can be diagnosed from the application logs without adding noisy logs to every method.

The logs should answer these questions:

- Which export job was created, started, completed, or failed?
- Which document failed or retried?
- Which external DingTalk operation failed or timed out?
- How many documents were collected, skipped, exported, and failed?

## Scope

In scope:

- `DingtalkMarkdownExportController`
- `DingtalkMarkdownExportServiceImpl`
- `DingtalkDocumentTaskScheduler`
- `DingtalkDocumentExportWorker`
- `DingtalkDocumentCollector`
- `DingtalkWikiPathResolver`
- `DingtalkHttpClient`
- logging configuration in `application.yml`

Out of scope:

- Logging every mapper call.
- Enabling MyBatis SQL logs by default.
- Logging secrets, access tokens, full download URLs, or DingTalk app credentials.
- Changing export behavior, retry behavior, or API responses.

## Approach

Use Lombok `@Slf4j`, which is already available through the project dependencies.

Default application logs stay at `INFO` for `com.example.dataplatform`. More detailed module diagnostics are implemented with `DEBUG` logs so they can be enabled when needed without changing code.

## Log Levels

`INFO`:

- API create request accepted.
- Export job created.
- Export job started.
- Documents collected and export plan created.
- Export job finished with final counts.
- Single document export succeeded when this is valuable for tracing job progress.

`WARN`:

- Retriable document export failure.
- Referenced document or attachment export fallback.
- DingTalk export task returns a failed status.
- Stale running documents are marked failed.

`ERROR`:

- Export job fails unexpectedly.
- Single document exhausts all retries.
- DingTalk HTTP call fails after receiving an invalid or unsuccessful response.

`DEBUG`:

- Job query requests.
- Parsed wiki path and resolved workspace or folder identifiers.
- Batch document insert sizes.
- Per-document export attempt start.
- DingTalk submit, poll, download, and response status details that do not expose secrets.
- Sync state upsert counts.

## Log Context

Job-level logs include:

- `jobId`
- `wikiPath`
- `workspaceName`
- `includeSubfolders`
- `outputDirectory`
- document counts where available

Document-level logs include:

- `jobId`
- `dentryUuid`
- `docName`
- attempt number
- status
- local output path where useful

DingTalk client logs include:

- operation name
- HTTP method or endpoint category
- DingTalk task id when available
- response code or error code

Sensitive values must not be logged:

- `appSecret`
- access token
- full download URL
- request authorization data

## Configuration

Add logging configuration to `application.yml`:

- Console pattern includes timestamp, level, thread, logger, and message.
- `com.example.dataplatform` defaults to `INFO`.
- `com.example.dataplatform.dingtalk` can be overridden with an environment variable to `DEBUG`.

Example behavior:

- Normal run: important job lifecycle logs appear.
- Debug run: set an environment variable to show detailed DingTalk export diagnostics.

## Error Handling

The logging enhancement does not change exception handling. Existing exceptions still drive job and document status updates.

When logging caught exceptions:

- Use stack traces for task-level unexpected failures and final document failures.
- Use concise warning messages for retries to avoid repeated noisy stack traces.
- Keep the original exception object at the final failure log point.

## Testing

Run the existing Maven test suite after implementation.

Add or update focused tests only if the implementation changes behavior. Since this design only adds logs and configuration, existing behavior tests should remain sufficient unless a class requires structural changes to expose safe logging helpers.

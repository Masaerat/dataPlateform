# Data Platform Wiki Sync Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the first backend foundation for a DingTalk wiki document sync and tag query service.

**Architecture:** Create a modular Spring Boot backend with clear packages for DingTalk integration, sync jobs, document storage, conversion, wiki indexing, and REST APIs. Phase one uses MySQL metadata plus server-local document files, while DingTalk calls are abstracted behind interfaces so tests can use fakes.

**Tech Stack:** Java 21, Spring Boot, Spring Web, MyBatis, MySQL, Flyway, Spring Scheduler, Apache Maven, Docker Compose.

## Global Constraints

- Phase one does not implement RAG, vector search, full-text search, formal admin UI, object storage, microservices, or complex permissions.
- Manual tags must never be deleted by document synchronization.
- Automatic tags are regenerated from DingTalk workspace and folder paths during sync.
- Query APIs read MySQL metadata and must not scan the local document directory.
- DingTalk API calls are wrapped behind connector interfaces and are not called by automated tests.
- Document files are stored under a configurable local root directory.

---

## File Structure

```text
pom.xml
docker-compose.yml
.gitignore
src/main/java/com/example/dataplatform/DataPlatformApplication.java
src/main/java/com/example/dataplatform/common/result/ApiError.java
src/main/java/com/example/dataplatform/common/exception/GlobalExceptionHandler.java
src/main/java/com/example/dataplatform/common/exception/BusinessException.java
src/main/java/com/example/dataplatform/common/exception/ErrorCode.java
src/main/java/com/example/dataplatform/config/WikiStorageProperties.java
src/main/java/com/example/dataplatform/controller/WikiDocumentController.java
src/main/java/com/example/dataplatform/controller/SyncController.java
src/main/java/com/example/dataplatform/service/WikiDocumentService.java
src/main/java/com/example/dataplatform/service/impl/WikiDocumentServiceImpl.java
src/main/java/com/example/dataplatform/mapper/WikiDocumentMapper.java
src/main/java/com/example/dataplatform/entity/WikiDocument.java
src/main/java/com/example/dataplatform/dto/SyncDTO.java
src/main/java/com/example/dataplatform/vo/DocumentVO.java
src/main/java/com/example/dataplatform/enums/TagSource.java
src/main/java/com/example/dataplatform/enums/SyncJobStatus.java
src/main/java/com/example/dataplatform/util/TagGenerator.java
src/main/resources/application.yml
src/main/resources/mapper/WikiDocumentMapper.xml
src/main/resources/db/migration/V1__create_wiki_tables.sql
src/test/java/com/example/dataplatform/util/TagGeneratorTest.java
```

## Task 1: Project Skeleton

**Files:**
- Create: `pom.xml`
- Create: `.gitignore`
- Create: `src/main/java/com/example/dataplatform/DataPlatformApplication.java`
- Create: `src/main/resources/application.yml`

**Interfaces:**
- Produces: runnable Spring Boot application class `DataPlatformApplication`.

- [ ] **Step 1: Generate Spring Boot project**

Create a Maven Spring Boot project with Java 21, Spring Web, Validation, MyBatis, MySQL Driver, Flyway, Lombok, Spring Configuration Processor, and SpringDoc OpenAPI if available from the chosen Spring Boot generation source.

- [ ] **Step 2: Verify Maven**

Run:

```powershell
mvn -version
```

Expected: Apache Maven runs and reports Java 21.

- [ ] **Step 3: Verify app test phase**

Run:

```powershell
mvn test
```

Expected: tests pass.

- [ ] **Step 4: Commit**

```powershell
git add .
git commit -m "chore: scaffold spring boot backend"
```

## Task 2: Database Migration

**Files:**
- Create: `src/main/resources/db/migration/V1__create_wiki_tables.sql`

**Interfaces:**
- Produces: tables `wiki_document`, `wiki_document_file`, `wiki_tag`, `wiki_document_tag`, `wiki_sync_job`, and `wiki_sync_log`.

- [ ] **Step 1: Write migration**

Create MySQL DDL with bigint primary keys, DingTalk document unique keys, tag source enum-like varchar values, and indexes for tag queries.

- [ ] **Step 2: Run tests**

Run:

```powershell
mvn test
```

Expected: project compiles and tests pass.

- [ ] **Step 3: Commit**

```powershell
git add src/main/resources/db/migration/V1__create_wiki_tables.sql
git commit -m "feat: add wiki metadata schema"
```

## Task 3: Core Domain and Error Model

**Files:**
- Create: `src/main/java/com/example/dataplatform/common/exception/ErrorCode.java`
- Create: `src/main/java/com/example/dataplatform/common/exception/BusinessException.java`
- Create: `src/main/java/com/example/dataplatform/common/result/ApiError.java`
- Create: `src/main/java/com/example/dataplatform/common/exception/GlobalExceptionHandler.java`
- Create: `src/main/java/com/example/dataplatform/enums/TagSource.java`
- Create: `src/main/java/com/example/dataplatform/enums/SyncJobStatus.java`

**Interfaces:**
- Produces: `BusinessException(ErrorCode errorCode, String message)` and enums `TagSource`, `SyncJobStatus`.

- [ ] **Step 1: Add enums and exception types**

Define stable error codes including `DOCUMENT_NOT_FOUND` and `TAG_VALIDATION_FAILED`. Define tag sources `AUTO`, `MANUAL` and job statuses `PENDING`, `RUNNING`, `SUCCESS`, `PARTIAL_SUCCESS`, `FAILED`.

- [ ] **Step 2: Add global exception response**

Return JSON shape:

```json
{
  "error": {
    "code": "DOCUMENT_NOT_FOUND",
    "message": "Document not found"
  }
}
```

- [ ] **Step 3: Run tests**

Run:

```powershell
mvn test
```

Expected: project compiles and tests pass.

- [ ] **Step 4: Commit**

```powershell
git add src/main/java/com/example/dataplatform/common src/main/java/com/example/dataplatform/enums
git commit -m "feat: add core domain and api errors"
```

## Task 4: Tag Generation

**Files:**
- Create: `src/main/java/com/example/dataplatform/util/TagGenerator.java`
- Create: `src/test/java/com/example/dataplatform/util/TagGeneratorTest.java`

**Interfaces:**
- Produces: `List<String> generate(String workspaceName, List<String> folderPath)`.

- [ ] **Step 1: Write failing tests**

Test that workspace and path segments become unique tags, blank segments are ignored, and numeric prefixes like `06_项目管理` normalize to `项目管理`.

- [ ] **Step 2: Implement generator**

Use trimming, duplicate removal preserving order, and prefix normalization for `^[0-9]+[_\\-.\\s]+`.

- [ ] **Step 3: Run targeted test**

Run:

```powershell
mvn -Dtest=TagGeneratorTest test
```

Expected: tests pass.

- [ ] **Step 4: Commit**

```powershell
git add src/main/java/com/example/dataplatform/util/TagGenerator.java src/test/java/com/example/dataplatform/util/TagGeneratorTest.java
git commit -m "feat: generate wiki tags from dingtalk paths"
```

## Task 5: API Foundation

**Files:**
- Create: `src/main/java/com/example/dataplatform/controller/WikiDocumentController.java`
- Create: `src/main/java/com/example/dataplatform/controller/SyncController.java`
- Create: `src/main/java/com/example/dataplatform/service/WikiDocumentService.java`
- Create: `src/main/java/com/example/dataplatform/service/impl/WikiDocumentServiceImpl.java`

**Interfaces:**
- Produces REST endpoints for sync trigger, job lookup, tag listing, document query, document detail, content lookup, and manual tag replacement.

- [ ] **Step 1: Add service interface**

Create `WikiDocumentService` with methods for listing tags, searching documents by tags, reading details, reading content, replacing manual tags, triggering sync, and reading sync jobs.

- [ ] **Step 2: Add controllers**

Create controllers matching the phase-one API surface. Methods can return empty placeholder collections until mapper-backed implementation is added, but request and response contracts must compile.

- [ ] **Step 3: Run tests**

Run:

```powershell
mvn test
```

Expected: project compiles and tests pass.

- [ ] **Step 4: Commit**

```powershell
git add src/main/java/com/example/dataplatform/controller src/main/java/com/example/dataplatform/service
git commit -m "feat: add wiki api foundation"
```

## Self-Review

Spec coverage: the plan covers project scaffolding, schema, domain status, tag generation, API foundation, and future implementation boundaries.

Placeholder scan: controller methods may return empty placeholder collections only as a scaffold deliverable, not as finished product behavior. The follow-up implementation plan must replace them with mapper-backed behavior.

Type consistency: enum names, method names, and status values match the design document.

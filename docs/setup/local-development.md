# Local Development Setup

本文档说明如何在本机不使用 Docker 启动后端服务。

## 1. Required Software

- JDK 21
- Apache Maven 3.9.x
- MySQL 8
- Git

项目使用本机 Apache Maven，不使用 Maven Wrapper。

## 2. Initialize MySQL

确保本机 MySQL 已启动，然后在项目根目录执行：

```powershell
mysql -uroot -p < scripts/database/init-local-mysql.sql
```

默认数据库名：

```text
data_platform
```

应用首次启动时，Flyway 会自动执行 `data-platform-server/src/main/resources/db/migration` 下的表结构迁移。

## 3. Local Environment

默认 profile 是 `local`：

```text
SPRING_PROFILES_ACTIVE=local
```

默认连接信息位于 `data-platform-server/src/main/resources/application-local.yml`：

```text
DB_URL=jdbc:mysql://localhost:3306/data_platform
DB_USERNAME=root
DB_PASSWORD=root
WIKI_STORAGE_ROOT=%USERPROFILE%/data-platform/wiki-docs
```

如果你的 MySQL 密码不是 `root`，在 PowerShell 中覆盖：

```powershell
$env:DB_PASSWORD="your-password"
```

## 4. Run Backend

```powershell
cd data-platform-server
mvn spring-boot:run
```

## 5. API Documentation

Knife4j:

```text
http://localhost:8080/doc.html
```

OpenAPI JSON:

```text
http://localhost:8080/v3/api-docs
```

## 6. Tests

```powershell
cd data-platform-server
mvn test
```

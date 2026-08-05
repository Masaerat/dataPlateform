# 数据中台

数据中台后端项目，提供 Spring MVC、MyBatis 和钉钉文档交付能力。

## 项目结构

```text
dataPlatform/
  src/                     Spring Boot 源码
  pom.xml                  Maven 项目配置
  docs/                    项目统一大纲
  scripts/                 本地初始化脚本
  docker-compose.yml       后续部署参考
```

后端采用标准 SpringMVC 三层结构：

```text
controller -> service -> service.impl -> mapper -> MySQL
```

主要包结构：

```text
com.example.dataplatform
  controller/        Web Controller 层
  service/           Service 接口
  service/impl/      Service 实现
  mapper/            MyBatis Mapper
  entity/            数据库实体
  dto/               请求对象
  vo/                返回对象
  enums/             枚举
  util/              工具类
  common/            通用结果、异常
  config/            框架配置
```

## 本地开发

本地开发不依赖 Docker。先安装并启动本机 MySQL 8，然后执行：

```powershell
mysql -uroot -p < scripts/database/init-local-mysql.sql
mvn spring-boot:run
```

默认本地连接信息：

```text
DB_URL=jdbc:mysql://localhost:3306/data_platform
DB_USERNAME=root
DB_PASSWORD=123456
```

如需修改，使用环境变量覆盖即可。

## 测试

```powershell
mvn test
```

## 接口文档

启动后访问 Knife4j：

```text
http://localhost:8080/doc.html
```

OpenAPI JSON：

```text
http://localhost:8080/v3/api-docs
```

## 文档

- 项目框架大纲：`docs/project-outline.md`
- 文档交付模块说明：`docs/dev/document-delivery-module.md`

## 文档交付

外部系统通过 `/api/document-deliveries` 创建异步钉钉 Wiki 文档交付任务。创建请求需要 `X-Client-Id`、`X-Api-Key` 和 `Idempotency-Key`，服务返回 `202 Accepted`；调用方轮询任务，成功后下载 ZIP。当前仅支持 `REFRESH_IF_STALE`，`USE_CACHE` 和 `FORCE_REFRESH` 会被明确拒绝。

部署时必须通过环境变量提供 `DINGTALK_APP_KEY`、`DINGTALK_APP_SECRET`、`DINGTALK_OPERATOR_ID` 和 `DOCUMENT_DELIVERY_OUTPUT_DIRECTORY`，不得在配置文件中填写真实钉钉凭证。完整调用规则、错误码、保留期和全部环境变量见 `docs/dev/document-delivery-module.md`。

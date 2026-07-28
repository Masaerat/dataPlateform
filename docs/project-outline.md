# 数据中台项目框架大纲

## 1. 当前阶段

当前阶段只搭建项目框架，不定义具体业务模块、实体、接口和数据库表。

后续按模块开发时，再分别补充：

```text
Controller
Service
Mapper
Entity
DTO
VO
数据库迁移脚本
前端页面
```

## 2. 项目结构

项目采用前后端分离结构：

```text
dataPlateform/
  data-platform-server/    Spring Boot 后端服务
  data-platform-admin/     Vue 后台管理前端
  docs/                    项目统一大纲
  scripts/                 本地初始化脚本
  docker-compose.yml       后续部署参考
  README.md                项目入口说明
```

## 3. 后端框架结构

后端采用标准 SpringMVC 三层结构：

```text
Controller -> Service -> Mapper -> MySQL
```

后续业务代码按以下包组织：

```text
com.example.dataplatform
  controller/        HTTP 接口层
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

当前只保留框架基础类，不预置业务类。

## 4. 后端技术栈

```text
JDK: 21
Apache Maven: 3.8.6 或 3.9.x
Spring Boot: 3.5.16
Spring Web MVC
MyBatis Spring Boot Starter: 3.0.5
MySQL: 8.0.x 或 8.4.x
Flyway
Knife4j: 4.5.0
Lombok
```

## 5. 前端技术栈

后台管理前端后续采用：

```text
Vue 3
Vite
TypeScript
Element Plus
Pinia
Vue Router
Axios
```

当前只保留 `data-platform-admin` 占位目录，暂不初始化具体页面。

## 6. 已保留的后端基础能力

```text
Spring Boot 启动类
application.yml / application-local.yml
Knife4j OpenAPI 配置
MyBatis Mapper 扫描配置
通用业务异常 BusinessException
通用错误码 ErrorCode
统一异常处理 GlobalExceptionHandler
统一错误响应 ApiError
MySQL 本地初始化脚本
Flyway 迁移目录占位
```

## 7. 本地开发

本地开发使用本机 Apache Maven 和本机 MySQL，不依赖 Maven Wrapper。

初始化数据库：

```powershell
mysql -uroot -p < scripts/database/init-local-mysql.sql
```

启动后端：

```powershell
cd data-platform-server
mvn spring-boot:run
```

运行测试：

```powershell
cd data-platform-server
mvn test
```

Knife4j 地址：

```text
http://localhost:8080/doc.html
```

## 8. 开发约束

```text
不提前定义业务实体
不提前定义业务 Controller
不提前定义业务数据库表
不提前写具体业务 Service
按模块开发时再补充对应三层代码
```

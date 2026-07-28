# Data Platform

数据中台项目框架。

当前阶段只搭建前后端分离和 SpringMVC 三层开发框架，不预置具体业务模块。

## Project Structure

```text
dataPlateform/
  data-platform-server/    Spring Boot 后端服务
  data-platform-admin/     Vue 后台管理前端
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

当前后端只保留框架基础类，业务模块后续按模块新增。

## Local Development

本地开发不依赖 Docker。先安装并启动本机 MySQL 8，然后执行：

```powershell
mysql -uroot -p < scripts/database/init-local-mysql.sql
cd data-platform-server
mvn spring-boot:run
```

默认本地连接信息：

```text
DB_URL=jdbc:mysql://localhost:3306/data_platform
DB_USERNAME=root
DB_PASSWORD=root
SPRING_PROFILES_ACTIVE=local
```

如需修改，使用环境变量覆盖即可。

## Test

```powershell
cd data-platform-server
mvn test
```

## API Docs

启动后访问 Knife4j：

```text
http://localhost:8080/doc.html
```

OpenAPI JSON：

```text
http://localhost:8080/v3/api-docs
```

## Documents

- 项目框架大纲：`docs/project-outline.md`

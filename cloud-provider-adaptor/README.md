# cloud-provider-adaptor

独立运行的云厂商适配器服务，为 CacheCloud 提供云凭证管理、区域/可用区/规格/镜像查询、VPC/子网管理以及云主机生命周期管理 HTTP API（`/v1/**`）。

详细设计与实施计划见：
- [Adaptor 详细设计](../docs/design/2026-12-01-cloud-provider-adaptor-detailed-design.md)
- [CacheCloud 集成详细设计](../docs/design/2026-12-01-cachecloud-cloud-vm-integration-detailed-design.md)
- [里程碑计划](../docs/plans/2026-12-01-milestones.md)

## 构建与测试

本地请使用 JDK 11（CI 使用 JDK 8）：

```bash
# 仅构建本模块
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor clean package

# 仅运行本模块单元测试（仅本模块启用了 surefire 测试）
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor test

# 全仓库构建（CI 一致性检查）
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B package
```

## 本地启动

1. 初始化本地 MySQL（`sql/1.0.sql`）或启动 `docker/docker-compose.yml`。
2. 设置必要环境变量并启动可执行 jar（默认端口 `8081`，actuator 端口 `8889`）：

```bash
CPA_CREDENTIAL_ENCRYPT_KEY=$(openssl rand -base64 32) \
CPA_CLIENT_CACHECLOUD_WEB_SECRET=dev \
CPA_BOOTSTRAP_SSH_PASSWORD=cachecloud-open \
java -jar cloud-provider-adaptor/target/cloud-provider-adaptor.jar --spring.profiles.active=local
```

3. 健康检查与签名调用示例：

```bash
curl -s http://127.0.0.1:8889/actuator/health
CPA_AK=cachecloud-web CPA_SK=dev bash cloud-provider-adaptor/script/cpa-curl.sh GET /v1/providers
```

## 端口与配置

| 项目 | 值 |
|---|---|
| 应用端口 | `8081`（`online` 仅绑定 `127.0.0.1`，`local` 绑定 `0.0.0.0`） |
| Actuator 端口 | `8889`（仅暴露 `health,info,metrics,prometheus`） |
| 数据库 Schema | `cloud_provider_adaptor`（见 `sql/1.0.sql`） |
| API 文档 | `/swagger-ui.html`、`/v2/api-docs` |

## 依赖基线

M0 阶段（不含云厂商 SDK，无 `log4j-api`）的 `mvn -pl cloud-provider-adaptor dependency:tree` 核心直接依赖：

```text
com.sohu.tv:cloud-provider-adaptor:jar:1.0-SNAPSHOT
+- org.springframework.boot:spring-boot-starter-web:jar:2.2.9.RELEASE:compile
+- org.springframework.boot:spring-boot-starter-validation:jar:2.2.9.RELEASE:compile
+- org.springframework.boot:spring-boot-starter-jdbc:jar:2.2.9.RELEASE:compile
+- org.springframework.boot:spring-boot-starter-actuator:jar:2.2.9.RELEASE:compile
+- org.springframework.boot:spring-boot-starter-logging:jar:2.2.9.RELEASE:compile (log4j-api / log4j-to-slf4j 已排除)
+- org.mybatis.spring.boot:mybatis-spring-boot-starter:jar:2.1.4:compile
+- com.zaxxer:HikariCP:jar:3.3.1:compile
+- mysql:mysql-connector-java:jar:8.0.29:compile
+- org.projectlombok:lombok:jar:1.18.30:provided
+- com.google.guava:guava:jar:32.1.2-jre:compile
+- io.springfox:springfox-swagger2:jar:2.9.2:compile
+- io.springfox:springfox-swagger-ui:jar:2.9.2:compile
+- org.springframework.boot:spring-boot-starter-test:jar:2.2.9.RELEASE:test
\- junit:junit:jar:4.13.1:test
```

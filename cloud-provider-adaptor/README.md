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

将在 M0.7 完成后记录 `mvn dependency:tree` 输出。

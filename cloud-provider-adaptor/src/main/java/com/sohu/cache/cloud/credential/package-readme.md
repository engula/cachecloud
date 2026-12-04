# `com.sohu.cache.cloud.credential`

云凭证持久化、静态加密、脱敏视图、引用删除保护、验证/重置/AssumeRole 模板与访问审计。

## 类清单
- `entity/CloudCredential`、`entity/CloudAuditLog` — 对应 `cloud_credential` 与 `cloud_audit_log` 表。
- `dao/CloudCredentialDao`、`dao/CloudAuditLogDao` — MyBatis 接口，SQL 位于 `resources/mapper/CloudCredentialDao.xml` 与 `CloudAuditLogDao.xml`（全部参数化 `#{}`）。
- `dto/*` — 请求与脱敏响应模型（`CreateCredentialRequest`、`CreateCredentialResponse`、`UpdateCredentialRequest`、`CredentialVO`、`VerifyResultVO`、`AssumeRoleTemplateVO`）。
- `CredentialMasker` — AccessKey、ExternalId 与 ARN 账号 ID 脱敏纯工具。
- `AuditLogService` — 写入脱敏审计记录，自动关联 MDC 中的 `requestId`；`requestId` 与 `clientIp` 均按列宽截断。
- `AssumeRoleTemplateService` — 为 AWS IAM、阿里云 RAM 与 GCP Service Account Impersonation 生成最小权限策略、信任/绑定策略模板及 CLI 配置命令。
- `CredentialService` — 凭证 CRUD、四类认证模式校验矩阵（`AK_SK`/`STS_TOKEN`/`ASSUME_ROLE`/`RUNTIME_IDENTITY`，含 GCP Service Account JSON 自动提取 `client_email`/`projectId`、GCP OAuth2 `STS_TOKEN`、`extraJson` 反序列化）、轮换与缓存驱逐、`verify`/`reset`/`assumeRoleTemplate`、引用删除保护及解密入口 `loadDto(id)`（含 `CREDENTIAL_EXPIRED` 检查）与 `loadDtoForWrite(id)`（含 `CREDENTIAL_EXPIRING` 15 分钟窗口检查）；提供 `seedLocalDockerIfEnabled()`。
- `LocalDockerCredentialSeeder` — 本地 Docker 模式启动种子（`@Order(10)`，晚于 `StartupValidator`）。
- `CredentialController` — `/v1/credentials` REST 接口。

## 事务边界
- `CredentialService.create/update/delete` 标注 `@Transactional`：凭证写与审计行写是**同一个工作单元**，审计写失败（运行时异常，例如 MySQL 1406/连接中断）时凭证写一并回滚，客户端重试不会撞 `uk_name` 变成粘滞失败。
- 事务管理器由 Spring Boot 自动配置提供（`DataSourceTransactionManagerAutoConfiguration` + `TransactionAutoConfiguration`，模块已依赖 `spring-boot-starter-jdbc` 与 `mybatis-spring-boot-starter`），模块内无需额外声明 `DataSourceTransactionManager` / `@EnableTransactionManagement`。
- `verify()` **不**加事务：校验失败需要把失败结论落库并写 VERIFY 审计行，若与抛出的异常同处一个事务，回滚会把失败记录一起抹掉。
- `AuditLogService.log` 参与调用方事务（默认 `REQUIRED` 传播）。

## 指纹判别式（`secret_fingerprint` 的输入）
判别式经 `SecretFingerprint`（HMAC-SHA256 + 主密钥）计算后落库，规则如下：

| 认证类型 | 判别式 |
|---|---|
| `AK_SK` / 非 GCP `STS_TOKEN` | `accessKeyId` |
| `ASSUME_ROLE` | `roleArn` |
| `RUNTIME_IDENTITY` | `runtime`（GCP 为 `runtime:<projectId>`） |
| GCP `STS_TOKEN`（OAuth2） | `oauth2:<projectId>:<主体>` |

GCP OAuth2 的主体取值优先级：`extraJson` 的 `sub`/`subject` → JWT 令牌的 `sub` 声明 → 令牌 SHA-256 摘要（此时只有**完全相同的令牌**才视为同一身份）。
同一 project 下的两个 service account（或 SA + impersonated identity）是两个身份，必须能同时创建；只有同一主体才返回 409。

## 请求参数长度上限
`CreateCredentialRequest` / `UpdateCredentialRequest` 上按列宽做 `@Size` 校验，超长直接返回 400 `INVALID_PARAM`（而不是入库时被 MySQL 1406 拒绝返回 500）：

| 字段 | 上限 | 对应列 |
|---|---|---|
| `name` | 64 | `cloud_credential.name` |
| `providerCode` | 32 | `cloud_credential.provider_code` |
| `roleArn` | 512 | `cloud_credential.role_arn` |
| `roleSessionName` | 64 | `cloud_credential.role_session_name` |
| `baseSource` | 16 | `cloud_credential.base_source` |
| `externalId` | 256 | `cloud_credential.external_id` |
| `sessionPolicy` | 2048 | `cloud_credential.session_policy_json` |
| `accountAlias` | 128 | `cloud_credential.account_alias` |
| `extraJson` | 2048 | `cloud_credential.extra_json` |

按认证类型才必填的字段（如 `ASSUME_ROLE` 的 `roleArn`）不做 DTO 级 `@NotBlank`，仍由 `CredentialService` 的校验矩阵判定，缺省时同样返回 400 `INVALID_PARAM`。

## 审计写入约束
- `cloud_audit_log.request_id` 列宽 64，`AuditLogService` 写入前截断到 64 字符（`X-Request-Id` 请求头不在 HMAC 签名字段内，调用方可自由设置，不截断会触发 MySQL 1406）。
- `cloud_audit_log.client_ip` 列宽 64，写入前截断到 64 字符（来源是原始远端地址，长度不可控）。
- `cloud_audit_log.detail` 列宽 512，写入前截断到 512 字符。

## 分页
`page` 被裁剪到 `[1, 1000000]`，偏移量用 `long` 计算后再落到 `int`，避免 `(page-1)*size` 溢出成负数导致 `LIMIT` 语法错误。

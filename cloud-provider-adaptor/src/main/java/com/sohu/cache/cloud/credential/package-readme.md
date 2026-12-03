# `com.sohu.cache.cloud.credential`

云凭证持久化、静态加密、脱敏视图、引用删除保护、验证/重置/AssumeRole 模板与访问审计。

## 类清单
- `entity/CloudCredential`、`entity/CloudAuditLog` — 对应 `cloud_credential` 与 `cloud_audit_log` 表。
- `dao/CloudCredentialDao`、`dao/CloudAuditLogDao` — MyBatis 接口，SQL 位于 `resources/mapper/CloudCredentialDao.xml` 与 `CloudAuditLogDao.xml`（全部参数化 `#{}`）。
- `dto/*` — 请求与脱敏响应模型（`CreateCredentialRequest`、`CreateCredentialResponse`、`UpdateCredentialRequest`、`CredentialVO`、`VerifyResultVO`、`AssumeRoleTemplateVO`）。
- `CredentialMasker` — AccessKey、ExternalId 与 ARN 账号 ID 脱敏纯工具。
- `AuditLogService` — 写入脱敏审计记录，自动关联 MDC 中的 `requestId`。
- `AssumeRoleTemplateService` — 为 AWS IAM、阿里云 RAM 与 GCP Service Account Impersonation 生成最小权限策略、信任/绑定策略模板及 CLI 配置命令。
- `CredentialService` — 凭证 CRUD、四类认证模式校验矩阵（`AK_SK`/`STS_TOKEN`/`ASSUME_ROLE`/`RUNTIME_IDENTITY`，含 GCP Service Account JSON 自动提取 `client_email`/`projectId`、GCP OAuth2 `STS_TOKEN`、`extraJson` 反序列化）、轮换与缓存驱逐、`verify`/`reset`/`assumeRoleTemplate`、引用删除保护及解密入口 `loadDto(id)`（含 `CREDENTIAL_EXPIRED` 检查）与 `loadDtoForWrite(id)`（含 `CREDENTIAL_EXPIRING` 15 分钟窗口检查）；提供 `seedLocalDockerIfEnabled()`。
- `LocalDockerCredentialSeeder` — 本地 Docker 模式启动种子（`@Order(10)`，晚于 `StartupValidator`）。
- `CredentialController` — `/v1/credentials` REST 接口。

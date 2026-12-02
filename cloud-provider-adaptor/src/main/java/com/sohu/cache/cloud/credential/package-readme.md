# `com.sohu.cache.cloud.credential`

云凭证持久化、静态加密、脱敏视图、引用删除保护与访问审计。

## 类清单
- `entity/CloudCredential`、`entity/CloudAuditLog` — 对应 `cloud_credential` 与 `cloud_audit_log` 表。
- `dao/CloudCredentialDao`、`dao/CloudAuditLogDao` — MyBatis 接口，SQL 位于 `resources/mapper/CloudCredentialDao.xml` 与 `CloudAuditLogDao.xml`（全部参数化 `#{}`）。
- `dto/CreateCredentialRequest`、`CreateCredentialResponse`、`CredentialVO` — 请求与脱敏响应模型。
- `CredentialMasker` — AccessKey、ExternalId 与 ARN 账号 ID 脱敏纯工具。
- `AuditLogService` — 写入脱敏审计记录，自动关联 MDC 中的 `requestId`。
- `CredentialService` — 凭证 CRUD、指纹查重、校验、引用保护与唯一解密入口 `loadDto(id)`；提供 `seedLocalDockerIfEnabled()`。
- `LocalDockerCredentialSeeder` — 本地 Docker 模式启动种子（`@Order(10)`，晚于 `StartupValidator`）。
- `CredentialController` — `/v1/credentials` REST 接口。

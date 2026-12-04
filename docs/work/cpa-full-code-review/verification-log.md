# Verification log — 全量审查修复（Round 1 + Agent 2 复审修复）

**分支:** `fix/cpa-review-findings` · **日期:** 2026-12-03 · **JDK:** 11（CI 以 1.8 编译）

---

## 1. 自动化测试证据

### 1.1 适配器模块套件（`cloud-provider-adaptor`）

```
$ JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B -pl cloud-provider-adaptor clean package
[INFO] Tests run: 435, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

基线对照：审查前 `Tests run: 230, Failures: 0, Errors: 0` → 修复后 `435`（新增 205 条回归测试）。

### 1.2 `cachecloud-web` 集成套件

```
$ JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B -pl cachecloud-web test
[INFO] Tests run: 45, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```
（基线 43 → 45；新增 `saveLaunchSettings` 透传 `vpcId` 的两个用例。）

### 1.3 全 reactor（CI 等价）

```
$ JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B package
[INFO] Reactor Summary for cachecloud-parent 1.0-SNAPSHOT:
[INFO] cachecloud-parent .................................. SUCCESS
[INFO] cachecloud-custom .................................. SUCCESS
[INFO] cachecloud-web ..................................... SUCCESS
[INFO] cloud-provider-adaptor ............................. SUCCESS
[INFO] BUILD SUCCESS
```

### 1.4 Java 8 API 约束

Agent 2 用 `javac --release 8` 直接编译主源码与测试源码，均通过（exit 0）——注意 Maven compiler plugin 3.1 会忽略 `maven.compiler.release`，因此 CI 的 `source/target 1.8` 单独并不能拦住 Java 9+ API。

---

## 2. Agent 2 复审（安全清单）结论

| 项 | 结论 |
|---|---|
| 认证 / 签名 / 重放 | ✅ 未被削弱：nonce 改为验签后写入，坏签名不消耗 nonce，正确签名的重放仍被拒 |
| 事务边界 | ✅ `@Transactional` 无自调用陷阱；`verify()` 刻意非事务（失败记录必须留存） |
| 审计轨迹 | ✅ request_id/client_ip 截断到列宽；`verify()` 失败也写 VERIFY 行并置 `last_verify_ok=0` |
| SQL 注入 / 命令注入 | ✅ 新增 SQL 全部参数化；GCP `filter=` 是 URL 编码的查询参数；docker 仍只用 argv 向量，SSH 密码改走 `--env-file`（不再出现在命令行） |
| 秘密泄漏 | ✅ 无新日志/落库的密钥；脱敏实测覆盖 `secretAccessKey`/`aws_secret_access_key`/`x-amz-security-token`/`clientSecret`/`password`/`token` |
| 契约 §15 | ✅ 逐条核对：`deleteInstance(releaseDisks, force)`、`intraCidrs`、`rootDeviceName`、`VmFilter.action`、价格表 `{"currency","providers"}`、`idempotencyKey`、launch-settings 补丁语义、未知 provider → 404、405/406/415、未知路径统一信封 |

Agent 2 提出的 10 条问题（3 medium / 6 low / 1 pre-existing）已全部处理或明确记录。

---

## 3. 手工验证

### 3.1 本地开发虚机基础镜像（对齐 `~/ws/cloud-redis-manager/scripts/dev-hosts/Dockerfile`）

```
$ docker build -t cpa-dev-vm:debian-12 cloud-provider-adaptor/docker/dev-vm
$ docker build --build-arg BASE_IMAGE=ubuntu:22.04 -t cpa-dev-vm:ubuntu-22.04 cloud-provider-adaptor/docker/dev-vm
# 两个镜像均构建成功（debian 103MB / ubuntu 93.1MB）
```

密码模式（debian 基础镜像）：
```
$ docker run -d --name cpa-dev-vm-test -e CPA_SSH_USER=cachecloud-open -e CPA_SSH_UID=400 \
    -e CPA_SSH_MODE=password -e CPA_SSH_PASSWORD=devpass cpa-dev-vm:debian-12
running
uid=400(cachecloud-open) gid=400(cachecloud-open)        # 用户与 uid 正确
PubkeyAuthentication yes / PasswordAuthentication yes / PermitRootLogin no
HAS_PASSWORD                                          # 密码已写入
drwxr-xr-x ... /opt/cachecloud/conf ; /data/redis      # CacheCloud 目录已建
Server listening on 0.0.0.0 port 22.                    # sshd 正常
$ ssh ... cachecloud-open@<ip> 'echo PASSWORD_LOGIN_OK'
PASSWORD_LOGIN_OK
```

公钥模式（ubuntu 基础镜像）：
```
PubkeyAuthentication yes / PasswordAuthentication no / PermitRootLogin no
authorized_keys 行数 = 1
$ ssh -i devvm-key ... 'id; sudo -n id -u'
uid=400(cachecloud-open) ...        LOGIN_OK      0      # 免密 sudo 可用
```

### 3.2 `sql/1.1.sql` 与开发栈

- `sql/1.1.sql` 的 ALTER 已加库名限定（`cloud_provider_adaptor.*`），可在任意默认库上下文执行。
- `docker-compose.yml` 增加一次性 `db-upgrade` 服务应用 1.1；`docker compose config` 渲染通过，`db-upgrade` 固定地址 `172.28.0.5`（保留段内，不与适配器 `.11+` 静态池冲突）。
- 已有开发库的列宽升级由 `db-upgrade` 服务在 `docker compose up` 时完成（Agent 2 复核：`access_key_secret → text`、`instance_id → varchar(128)`、`resource_id → varchar(128)`）。

### 3.3 `cloud_vm.update_time` 推进（M2）

在 MySQL 8.0 上实测：
```
UPDATE cloud_vm SET update_time = update_time, status='RUNNING'  -> update_time 不推进（旧行为）
UPDATE cloud_vm SET update_time = NOW(),     status='RUNNING'  -> update_time 推进（修复后）
```
并用 MyBatis `XMLMapperBuilder` 渲染真实 SQL，确认三种补丁形态均为合法语句。

### 3.4 systemd 单元

```
$ systemd-analyze verify cloud-provider-adaptor/deploy/systemd/cloud-provider-adaptor.service
# 无诊断输出（exit 0）
```
`cachecloud-web.service` 的 `ReadWritePaths` 增加 `/data`（其 online 日志目录是 `/data/logs`，此前在 `ProtectSystem=strict` 下不可写）。

---

## 4. 需要真实云账号才能验证的项（未验证，不做断言）

| 项 | 说明 |
|---|---|
| Aliyun `DeleteWithDisks=false` | 固定版本 SDK 无该字段，实现是复用 SDK 的 `callApi` 形态补查询参数；需真实账号确认磁盘保留 |
| GCP `autoDelete=false` PATCH | 请求形态正确，但「磁盘真的保留」需真实项目确认；失败时操作显式报错，不会静默删盘 |
| AWS `modifyInstanceAttribute(blockDeviceMappings)` | 同上，需真实 AMI 确认根/数据卷保留 |
| GCP `aggregated/instances` 服务端 `filter=` | 假设 API 接受该过滤；已实现 `INVALID_ARGUMENT` 回退到全量扫描，但「过滤生效且命中」需真实项目确认 |
| AWS AMI `RootDeviceName` | 属性读取正确，但「根卷真的挂上」需真实 AMI 确认 |

以上均已在对应 provider 的 `package-readme.md` 中标注为需冒烟验证。

---

## 5. 验收场景对照（设计 §15）

| 场景 | 验证方式 |
|---|---|
| 405/415/406 不再变成 500 | `GlobalExceptionHandlerTest`（MockMvc） |
| 坏签名不消耗 nonce | `HmacAuthFilterTest` |
| 未知路径返回统一信封 | `ApiErrorAttributesTest` |
| 凭证写入与审计原子 | `CredentialServiceTransactionTest`（真实事务代理 + 记录型 DataSource） |
| `PENDING` 操作被回收 | `OperationPollerTest#reapsStalePendingOperationAsFailed` |
| 同步不夺取他凭证资源 | `NetworkServiceTest` |
| 多子网安全组放通全部网段 | `VmServiceTest` + 三个 provider 的 `ensureSecurityGroup` 用例 |
| `releaseDisks=false` 保留磁盘 | 三个 provider 的 delete 用例（请求构造断言；真实效果见 §4） |
| AWS 根盘设备名取自 AMI | `AwsCloudProviderTest` |
| 副本可用区全部使用 + ANTI_AFFINITY 强制 | `ZonePlannerTest` / `LaunchRequestValidatorTest` |
| 同一 `idempotencyKey` 重试不重复创建 | `VmServiceTest#createRetryWithSameIdempotencyKeyReusesExistingInstanceRow` |
| 网络创建重试复用操作 | `NetworkServiceTest` |
| 删除完成时复核引用 | `OperationPollerTest` |
| 脱敏覆盖 + 线性开销 | `SecretMaskingConverterTest` / `SecretMaskingConverterKeyNameTest` |

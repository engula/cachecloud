# 生产/预发同机部署指南（Co-located Deployment）

本目录提供 `cloud-provider-adaptor` 与 `cachecloud-web` 在同一台宿主机上通过 `127.0.0.1:8081` 协同部署的 systemd 单元模板与安全加固检查清单（对应设计文档 §10、§12）。

## 1. 部署拓扑与安全基线

- **同机回环隔离**：`cloud-provider-adaptor` 仅监听 `127.0.0.1:8081`（Actuator 仅监听 `127.0.0.1:8889`），不对外网或 VPC 其他主机暴露 HTTP 端口。
- **生产 Profile 强制校验**：`--spring.profiles.active=online` 下：
  - `server.address=127.0.0.1`
  - `cpa.docker.enabled=false`（`StartupValidator` 拒绝在非 `local*` 环境开启 Docker 模式）
  - `cpa.mock.enabled=false`（`StartupValidator` 拒绝在 `online` 环境开启 Mock 模式）
  - `cpa.network.enforce-mode=strict`（`StartupValidator` 启动时自动通过 IMDS 校验宿主机所在地域/VPC 与 `cpa.network.home.*` 一致，不一致则拒绝启动）
- **日志脱敏**：`logback-spring.xml` 全局启用 `SecretMaskingConverter`（`%maskedMsg`），自动脱敏 `accessKeySecret`、`secretKey`、`securityToken`、`sshPassword`、`userData`、`X-CPA-Signature`、`Authorization`、云厂商 AK（`AKIA`/`ASIA`/`LTAI`/`STS.`）及 PEM 私钥块。

## 2. 环境文件配置（权限必须为 `0600`）

创建运行用户与目录：

```bash
sudo useradd -r -s /sbin/nologin cachecloud
sudo mkdir -p /opt/cachecloud/{adaptor,web} /etc/cachecloud /var/log/cachecloud-adaptor /var/log/cachecloud /data/logs
sudo chown -R cachecloud:cachecloud /opt/cachecloud /var/log/cachecloud-adaptor /var/log/cachecloud /data
```

生成随机密钥（切勿复用默认测试密钥）：

```bash
# 32 字节 AES-256 主密钥（Base64）
openssl rand -base64 32
# 同机 HMAC-SHA256 共享密钥（32 字节 hex）
openssl rand -hex 32
```

### `/etc/cachecloud/cloud-provider-adaptor.env`

```ini
# 数据库（独立库 cloud_provider_adaptor）
CPA_DB_URL=jdbc:mysql://127.0.0.1:3306/cloud_provider_adaptor?useUnicode=true&characterEncoding=UTF8&autoReconnect=true&serverTimezone=Asia/Shanghai&useSSL=true
CPA_DB_USERNAME=cpa
CPA_DB_PASSWORD=<REPLACE_DB_PASSWORD>

# AES-256-GCM 凭证加密主密钥（32 字节 Base64）
CPA_CREDENTIAL_ENCRYPT_KEY=<REPLACE_32B_BASE64_KEY>

# HMAC-SHA256 调用方密钥（与 cachecloud-web.env 一致）
CPA_CLIENT_CACHECLOUD_WEB_SECRET=<REPLACE_HMAC_SECRET>

# SSH 引导配置（生产推荐使用 keypair 模式）
# ssh-mode=password 时必须提供 CPA_BOOTSTRAP_SSH_PASSWORD，否则启动自检（StartupValidator）直接拒绝启动
CPA_BOOTSTRAP_SSH_MODE=keypair
CPA_BOOTSTRAP_SSH_USER=cachecloud-open
CPA_BOOTSTRAP_SSH_PUBLIC_KEY=ssh-rsa <REPLACE_PUBLIC_KEY> cachecloud-web
CPA_BOOTSTRAP_KEY_PAIR_NAME=cachecloud-web

# 主网边界（strict 模式必填，须与宿主机 IMDS 一致；Spring 宽松绑定映射到 cpa.network.home.*）
CPA_NETWORK_HOME_PROVIDER_CODE=aws
CPA_NETWORK_HOME_REGION_ID=us-east-1
CPA_NETWORK_HOME_VPC_ID=vpc-xxxxxxxx
CPA_NETWORK_HOME_PRIVATE_IP=10.0.0.10
# 若允许已打通的对等/中转 VPC，可按逗号配置（映射到 cpa.network.allowed-vpcs）：
# CPA_NETWORK_ALLOWED_VPCS=vpc-peer-1,vpc-peer-2

# 日志目录（可选覆盖）
# systemd 单元已默认设置 CPA_LOG_DIR=/var/log/cachecloud-adaptor（与 ReadWritePaths 白名单一致），
# 只有需要换目录时才在此覆盖；ProtectSystem=strict 下该目录必须可写
CPA_LOG_DIR=/var/log/cachecloud-adaptor
```

### `/etc/cachecloud/cachecloud-web.env`

```ini
CPA_BASE_URL=http://127.0.0.1:8081
CPA_CLIENT_CACHECLOUD_WEB_SECRET=<REPLACE_SAME_HMAC_SECRET>
CPA_HOME_REGION_ID=us-east-1
CPA_HOME_VPC_ID=vpc-xxxxxxxx
```

收紧权限：

```bash
sudo chown cachecloud:cachecloud /etc/cachecloud/cloud-provider-adaptor.env /etc/cachecloud/cachecloud-web.env
sudo chmod 0600 /etc/cachecloud/cloud-provider-adaptor.env /etc/cachecloud/cachecloud-web.env
```

## 3. 安装并启动 systemd 服务

```bash
sudo cp deploy/systemd/cloud-provider-adaptor.service /etc/systemd/system/
sudo cp deploy/systemd/cachecloud-web.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now cloud-provider-adaptor.service
sudo systemctl enable --now cachecloud-web.service
```

## 4. 预发/上线验证清单

1. **端口监听检查**：确认 `8081` 与 `8889` 仅绑定 `127.0.0.1`：
   `ss -tlnp | grep -E '8081|8889'`
2. **健康探针**：
   `curl -fsS http://127.0.0.1:8889/actuator/health`
3. **未签名拦截验证**（应返回 HTTP 401）：
   `curl -i http://127.0.0.1:8081/v1/providers`
4. **已注册云厂商验证**：通过 `cachecloud-web` 管理台（`/manage/cloudVm/providers`）确认仅返回生产云厂商（`aliyun`、`aws`、`gcp`），不含 `docker` 或 `mock`。
5. **日志脱敏抽检**：检查 `/var/log/cachecloud-adaptor/cloud-provider-adaptor.log` 无任何密钥明文。

## 5. 密钥轮换（HMAC / 云凭证）

- **云凭证轮换**：推荐生产使用 `ASSUME_ROLE`（`baseSource=RUNTIME`）或 `RUNTIME_IDENTITY`，无需落盘长期 AK/SK；若使用 `AK_SK` / `STS_TOKEN`，在管理台更新凭证后会自动触发 `CredentialClientRegistry.evict()` 销毁旧 SDK 客户端连接。
- **HMAC 密钥轮换**：同步更新两个 `.env` 文件后依次重启 `cloud-provider-adaptor` 与 `cachecloud-web`。

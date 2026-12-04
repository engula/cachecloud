# 本地 Docker 开发模式指南

本目录提供 `cloud-provider-adaptor` 本地开发模式（将 Docker 容器模拟为云主机）的镜像、基础组件编排与资源仓库配置。

## 前置条件
- Linux 宿主机（容器桥接网段可直接路由；macOS/Windows 需将适配器与 `cachecloud-web` 同样运行在 `cpa-devnet` 网络内）
- Docker ≥ 20（含 `docker compose`）、JDK 11、Maven

## 1. 构建开发虚机镜像（首次执行一次）

基础镜像配方对齐 `~/ws/cloud-redis-manager/scripts/dev-hosts/Dockerfile`（精简发行版 + openssh-server + 常用工具，不预装业务组件），通过 `BASE_IMAGE` 构建参数切换发行版：

```bash
# Debian 12（默认，与 cpa.docker.images 的 cpa-dev-vm:debian-12 对应）
docker build -t cpa-dev-vm:debian-12 cloud-provider-adaptor/docker/dev-vm

# Ubuntu 22.04（与 cpa-dev-vm:ubuntu-22.04 对应）
docker build --build-arg BASE_IMAGE=ubuntu:22.04 \
  -t cpa-dev-vm:ubuntu-22.04 cloud-provider-adaptor/docker/dev-vm
```

镜像包含 `openssh-server`/`openssh-client`、`sudo`、`wget`、`tar`（`redis-install.sh` 在虚机内下载并解包 Redis 二进制包）、`curl`、`procps`、`ca-certificates`，入口脚本 `entrypoint.sh` 通过环境变量完成等同于 cloud-init 的初始化（创建 `cachecloud-open` 用户、设置密码或公钥、准备 `/opt/cachecloud/*` 与 `/data/redis` 并启动 `sshd`）。

## 2. 启动基础依赖栈（MySQL + Redis + Redis 二进制仓库）

```bash
docker compose -f cloud-provider-adaptor/docker/docker-compose.yml up -d
```

> 若宿主机 `3306` / `6379` 端口或 `172.28.0.0/24` 网段已被占用，可通过环境变量覆盖：
> ```bash
> CPA_MYSQL_PORT=3307 CPA_REDIS_PORT=6380 CPA_DOCKER_SUBNET=10.228.0.0/24 \
>   docker compose -f cloud-provider-adaptor/docker/docker-compose.yml up -d
> ```

### Redis 二进制包仓库（`cpa-dev-repo`）
- 执行以下命令在 Ubuntu 22.04 容器内编译并生成与 `cpa-dev-vm:ubuntu-22.04` glibc 兼容的 `redis-6.2.4-make.tar.gz`（写入 `cloud-provider-adaptor/docker/repo/redis/`，已由 `.gitignore` 忽略二进制包）：
  ```bash
  bash cloud-provider-adaptor/docker/build-redis-pkg.sh 6.2.4
  ```
- 在 `cachecloud_open.system_resource` 中将仓库地址（`type=1`）设为 `http://cpa-dev-repo`（末尾不带 `/redis`，部署脚本会自动拼接 `/redis/`）：
  ```sql
  UPDATE cachecloud_open.system_resource SET url = 'http://cpa-dev-repo' WHERE type = 1;
  ```

## 3. 启动适配器（local 模式）

```bash
# 密码模式（默认，与 cachecloud-web 本地种子配置一致）
CPA_CREDENTIAL_ENCRYPT_KEY=$(openssl rand -base64 32) \
CPA_CLIENT_CACHECLOUD_WEB_SECRET=dev \
CPA_BOOTSTRAP_SSH_PASSWORD=cachecloud-open \
java -jar cloud-provider-adaptor/target/cloud-provider-adaptor.jar --spring.profiles.active=local
```

### 公钥模式（RSA 专用开发密钥，禁止使用生产密钥）

```bash
ssh-keygen -t rsa -b 4096 -f ~/.ssh/cachecloud-dev -N ""
CPA_CREDENTIAL_ENCRYPT_KEY=$(openssl rand -base64 32) \
CPA_CLIENT_CACHECLOUD_WEB_SECRET=dev \
CPA_BOOTSTRAP_SSH_PUBLIC_KEY="$(cat ~/.ssh/cachecloud-dev.pub)" \
java -jar cloud-provider-adaptor/target/cloud-provider-adaptor.jar \
  --spring.profiles.active=local --cpa.bootstrap.ssh-mode=keypair
```

## 4. 状态查看与一键清理

```bash
CPA_AK=cachecloud-web CPA_SK=dev bash cloud-provider-adaptor/script/cpa-curl.sh GET /v1/local/status
CPA_AK=cachecloud-web CPA_SK=dev bash cloud-provider-adaptor/script/cpa-curl.sh POST /v1/local/reset
```

# 本地开发用「云主机」基础镜像（docker provider 把容器当作云主机）。
#
# 基础镜像配方对齐 ~/ws/cloud-redis-manager/scripts/dev-hosts/Dockerfile：
# 精简发行版 + openssh-server + 常用运维工具，不预装业务组件；
# 真正的初始化（用户、密码/公钥、目录）由入口脚本按环境变量完成，等价于 cloud-init。
#
# 构建：
#   docker build -t cpa-dev-vm:debian-12 cloud-provider-adaptor/docker/dev-vm
#   docker build --build-arg BASE_IMAGE=ubuntu:22.04 -t cpa-dev-vm:ubuntu-22.04 \
#     cloud-provider-adaptor/docker/dev-vm
ARG BASE_IMAGE=debian:bookworm-slim
FROM ${BASE_IMAGE}

ENV DEBIAN_FRONTEND=noninteractive

# openssh-server/client：SSH 服务与客户端（bootstrap 探活与安装脚本都依赖）
# sudo：/etc/sudoers.d 授权（CacheCloud 运维用户需要免密 sudo）
# wget/tar：redis-install.sh 在虚机内下载并解包 Redis 二进制包
# curl/procps/ca-certificates：诊断与下载
RUN apt-get update && apt-get install -y --no-install-recommends \
        openssh-server \
        openssh-client \
        sudo \
        wget \
        tar \
        curl \
        procps \
        ca-certificates \
    && rm -rf /var/lib/apt/lists/* \
    && mkdir -p /run/sshd /etc/ssh/sshd_config.d

COPY entrypoint.sh /entrypoint.sh
RUN chmod +x /entrypoint.sh

EXPOSE 22
ENTRYPOINT ["/entrypoint.sh"]

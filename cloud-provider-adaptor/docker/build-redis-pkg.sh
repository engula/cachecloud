#!/usr/bin/env bash
# 在 Ubuntu 容器中编译指定版本的 Redis，打包为 CacheCloud 部署所需的 <name>-make.tar.gz 并写入 docker/repo/redis/
# 用法: bash cloud-provider-adaptor/docker/build-redis-pkg.sh [6.2.4]
set -euo pipefail

VERSION="${1:-6.2.4}"
BUILD_IMAGE="${BUILD_IMAGE:-ubuntu:22.04}"
APT_MIRROR="${APT_MIRROR:-}"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
OUT_DIR="$SCRIPT_DIR/repo/redis"
OUT_FILE="redis-${VERSION}-make.tar.gz"

mkdir -p "$OUT_DIR"
TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

echo "=== 1. 下载 redis-${VERSION}.tar.gz ==="
curl -fsSL "https://download.redis.io/releases/redis-${VERSION}.tar.gz" -o "${TMP_DIR}/redis-${VERSION}.tar.gz"

DOCKER_ARGS=(--rm -v "$OUT_DIR:/out" -v "$TMP_DIR:/src:ro" -e "APT_MIRROR=${APT_MIRROR}")
if [ -n "${http_proxy:-}" ] || [ -n "${https_proxy:-}" ]; then
  DOCKER_ARGS+=(--network=host)
  [ -n "${http_proxy:-}" ] && DOCKER_ARGS+=(-e "http_proxy=${http_proxy}" -e "HTTP_PROXY=${http_proxy}")
  [ -n "${https_proxy:-}" ] && DOCKER_ARGS+=(-e "https_proxy=${https_proxy}" -e "HTTPS_PROXY=${https_proxy}")
fi

echo "=== 2. 在 ${BUILD_IMAGE} 容器中编译并打包 ${OUT_FILE} ==="
docker run --entrypoint bash "${DOCKER_ARGS[@]}" \
  "$BUILD_IMAGE" \
  -euo pipefail -c "
    export DEBIAN_FRONTEND=noninteractive
    if ! command -v gcc >/dev/null 2>&1 || ! command -v make >/dev/null 2>&1; then
      if [ -n \"\${APT_MIRROR}\" ]; then
        sed -i \"s|archive.ubuntu.com|\${APT_MIRROR}|g; s|security.ubuntu.com|\${APT_MIRROR}|g\" /etc/apt/sources.list
      fi
      apt-get update -qq
      apt-get install -y -qq --no-install-recommends build-essential tar pkg-config >/dev/null
    fi
    mkdir -p /tmp/build && cd /tmp/build
    tar -xzf \"/src/redis-${VERSION}.tar.gz\"
    cd \"redis-${VERSION}\"
    make -j\"\$(nproc)\" >/dev/null
    cd /tmp/build
    tar -czf \"/out/${OUT_FILE}\" \
      \"redis-${VERSION}/src/redis-server\" \
      \"redis-${VERSION}/src/redis-cli\" \
      \"redis-${VERSION}/src/redis-sentinel\" \
      \"redis-${VERSION}/src/redis-benchmark\" \
      \"redis-${VERSION}/src/redis-check-aof\" \
      \"redis-${VERSION}/src/redis-check-rdb\" \
      \"redis-${VERSION}/redis.conf\" \
      \"redis-${VERSION}/sentinel.conf\"
    ls -lh \"/out/${OUT_FILE}\"
  "
echo "[OK] 已生成 ${OUT_DIR}/${OUT_FILE}"

#!/usr/bin/env bash
set -euo pipefail

SSH_USER="${CPA_SSH_USER:-cachecloud-open}"
SSH_UID="${CPA_SSH_UID:-400}"
SSH_MODE="${CPA_SSH_MODE:-password}"
SSH_PASSWORD="${CPA_SSH_PASSWORD:-}"
SSH_PUBLIC_KEY="${CPA_SSH_PUBLIC_KEY:-}"

# 幂等创建 CacheCloud 运维组与用户（兼容容器 stop/start 重启）
if ! getent group "${SSH_USER}" >/dev/null 2>&1; then
  groupadd -g "${SSH_UID}" "${SSH_USER}" 2>/dev/null || groupadd "${SSH_USER}"
fi

if ! id -u "${SSH_USER}" >/dev/null 2>&1; then
  useradd -m -u "${SSH_UID}" -g "${SSH_USER}" -s /bin/bash "${SSH_USER}" 2>/dev/null \
    || useradd -m -g "${SSH_USER}" -s /bin/bash "${SSH_USER}"
fi

echo "${SSH_USER} ALL=(ALL) NOPASSWD:ALL" > /etc/sudoers.d/90-cachecloud
chmod 0440 /etc/sudoers.d/90-cachecloud

USER_HOME="$(getent passwd "${SSH_USER}" | cut -d: -f6)"
mkdir -p "${USER_HOME}/.ssh"
chmod 700 "${USER_HOME}/.ssh"

if [ -n "${SSH_PUBLIC_KEY}" ]; then
  printf '%s\n' "${SSH_PUBLIC_KEY}" > "${USER_HOME}/.ssh/authorized_keys"
  chmod 600 "${USER_HOME}/.ssh/authorized_keys"
fi
chown -R "${SSH_USER}:${SSH_USER}" "${USER_HOME}/.ssh"

if [ "${SSH_MODE}" = "keypair" ]; then
  passwd -l "${SSH_USER}" >/dev/null 2>&1 || true
  cat > /etc/ssh/sshd_config.d/99-cachecloud.conf <<'EOF'
PubkeyAuthentication yes
PasswordAuthentication no
PermitRootLogin no
EOF
else
  if [ -n "${SSH_PASSWORD}" ]; then
    printf '%s:%s\n' "${SSH_USER}" "${SSH_PASSWORD}" | chpasswd
  fi
  cat > /etc/ssh/sshd_config.d/99-cachecloud.conf <<'EOF'
PubkeyAuthentication yes
PasswordAuthentication yes
PermitRootLogin no
EOF
fi

# 创建 CacheCloud 所需目录并授权
mkdir -p /opt/cachecloud/conf /opt/cachecloud/data /opt/cachecloud/logs /tmp/cachecloud /data/redis
chown -R "${SSH_USER}:${SSH_USER}" /opt/cachecloud /tmp/cachecloud /data/redis

ssh-keygen -A >/dev/null 2>&1
exec /usr/sbin/sshd -D -e

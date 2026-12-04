#!/usr/bin/env bash
# cachecloud-web ↔ cloud-provider-adaptor 端到端回归（集成设计 §12.1）
#
# 与 script/local-loop.sh 的区别：那个脚本只打适配器自己的 HMAC API；
# 本脚本走 **cachecloud-web 的管理员 JSON 接口**（/manage/cloudVm/*），
# 因此能覆盖 web 侧的任务编排（submitProvision → waitOperation → checkSsh → registerMachine）、
# machine_info/machine_room 落库、主机池注册与释放等只有两侧串起来才会暴露的问题。
#
# 用法：
#   bash cachecloud-web/script/cloud-vm-e2e.sh
# 可覆盖的环境变量见下方「可配置项」。
set -euo pipefail

# ---------------------------------------------------------------------------
# 可配置项
# ---------------------------------------------------------------------------
REPO_ROOT="${REPO_ROOT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
CPA_PORT="${CPA_PORT:-8081}"
WEB_PORT="${WEB_PORT:-8080}"
CPA_BASE_URL="${CPA_BASE_URL:-http://127.0.0.1:${CPA_PORT}}"
WEB_BASE_URL="${WEB_BASE_URL:-http://127.0.0.1:${WEB_PORT}}"
CPA_AK="${CPA_AK:-cachecloud-web}"
CPA_SK="${CPA_SK:-dev-e2e-secret}"
MYSQL_HOST_PORT="${CPA_E2E_MYSQL_PORT:-3307}"     # dev 栈 MySQL 宿主机端口
REDIS_HOST_PORT="${CPA_E2E_REDIS_PORT:-6380}"     # dev 栈 Redis 宿主机端口
MYSQL_CONTAINER="${CPA_E2E_MYSQL_CONTAINER:-cpa-dev-mysql}"
MYSQL_ROOT_PASSWORD="${CPA_E2E_MYSQL_ROOT_PASSWORD:-root}"
DOCKER_NETWORK="${CPA_DOCKER_NETWORK:-cpa-devnet}"
SSH_PASSWORD="${CPA_BOOTSTRAP_SSH_PASSWORD:-cachecloud-open}"
SSH_USER="${CPA_BOOTSTRAP_SSH_USER:-cachecloud-open}"
IMAGE_TAG="${CPA_E2E_IMAGE_TAG:-cpa-dev-vm:ubuntu-22.04}"
TASK_TIMEOUT="${CPA_E2E_TASK_TIMEOUT:-180}"
KEEP_LOGS="${CPA_E2E_KEEP_LOGS:-0}"

LOG_DIR="${LOG_DIR:-/tmp/cachecloud-vm-e2e}"
CPA_LOG="${LOG_DIR}/cpa.log"
WEB_LOG="${LOG_DIR}/web.log"

STEP_NO=0
FAILURES=0

# ---------------------------------------------------------------------------
# 工具函数
# ---------------------------------------------------------------------------
log()  { echo "[$(date '+%H:%M:%S')] $*"; }
step() { STEP_NO=$((STEP_NO + 1)); echo; echo "=== 步骤 ${STEP_NO}: $* ==="; }
fail() { echo "[FAIL] $*" >&2; FAILURES=$((FAILURES + 1)); }
ok()   { echo "[OK]   $*"; }

die() { echo "[FATAL] $*" >&2; exit 1; }

mysql_dev() {
  # --raw：batch 模式默认会把 JSON 里的引号/反斜杠再转义一次，解析参数会失败
  docker exec -i "${MYSQL_CONTAINER}" mysql -uroot -p"${MYSQL_ROOT_PASSWORD}" --batch --raw --skip-column-names "$@"
}

web_get() {
  local path="$1"
  curl -sS -m 30 "${WEB_BASE_URL}${path}"
}

web_post() {
  local path="$1" body="$2"
  curl -sS -m 60 -X POST -H 'Content-Type: application/json' -d "${body}" "${WEB_BASE_URL}${path}"
}

# 从 JSON 里取值（支持 a.b.c 与 a[0].b）
json_get() {
  python3 -c '
import json, sys
data = json.load(sys.stdin)
cur = data
for part in sys.argv[1].split("."):
    if not part:
        continue
    if part.isdigit():
        cur = cur[int(part)]
    else:
        cur = cur[part]
print("" if cur is None else cur)
' "$1"
}

json_get_optional() {
  python3 -c '
import json, sys
data = json.load(sys.stdin)
cur = data
for part in sys.argv[1].split("."):
    try:
        if part.isdigit():
            cur = cur[int(part)]
        else:
            cur = cur[part]
    except Exception:
        print("")
        sys.exit(0)
print("" if cur is None else cur)
' "$1"
}

# 受管容器的静态 IP 列表（docker ps 不提供 IPAddress，需要逐个 inspect）
managed_container_ips() {
  local names ips=""
  names="$(docker ps --filter "label=cpa.managed=true" --format '{{.Names}}')"
  for name in ${names}; do
    ips="$(docker inspect -f "{{with index .NetworkSettings.Networks \"${DOCKER_NETWORK}\"}}{{.IPAddress}}{{end}}" "${name}" 2>/dev/null)"
    [[ -n "${ips}" ]] && echo "${name} ${ips}"
  done
}

wait_for_http() {
  local url="$1" name="$2" timeout="${3:-120}"
  local deadline=$((SECONDS + timeout))
  while (( SECONDS < deadline )); do
    if curl -sS -o /dev/null -m 3 "${url}" 2>/dev/null; then
      ok "${name} 已就绪: ${url}"
      return 0
    fi
    sleep 2
  done
  fail "${name} 未在 ${timeout}s 内就绪: ${url}"
  return 1
}

# 停掉后台 JVM：先 TERM，宽限期后 KILL，避免脚本挂在 wait 上
stop_pid() {
  local pid="$1"
  [[ -z "${pid}" ]] && return 0
  kill -0 "${pid}" 2>/dev/null || return 0
  kill "${pid}" 2>/dev/null || true
  for _ in $(seq 1 20); do
    kill -0 "${pid}" 2>/dev/null || return 0
    sleep 1
  done
  kill -9 "${pid}" 2>/dev/null || true
}

cleanup() {
  local rc=$?
  stop_pid "${CPA_PID:-}"
  stop_pid "${WEB_PID:-}"
  if [[ "${KEEP_LOGS}" != "1" && "${rc}" != "0" ]]; then
    echo "---- 适配器日志尾部 ----"; tail -30 "${CPA_LOG}" 2>/dev/null || true
    echo "---- web 日志尾部 ----";    tail -30 "${WEB_LOG}" 2>/dev/null || true
  fi
  echo "日志目录: ${LOG_DIR}"
  exit "${rc}"
}
# EXIT / INT / TERM 都要走 cleanup：否则脚本被 timeout 杀掉时，后台 JVM 会残留并占住端口
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

# ---------------------------------------------------------------------------
step "前置检查：docker / dev 栈 / 镜像"
# ---------------------------------------------------------------------------
command -v docker >/dev/null || die "需要 docker"
docker ps --format '{{.Names}}' | grep -q "${MYSQL_CONTAINER}" \
  || die "未找到 MySQL 容器 ${MYSQL_CONTAINER}，请先 docker compose -f cloud-provider-adaptor/docker/docker-compose.yml up -d"

SUBNET="$(docker network inspect "${DOCKER_NETWORK}" -f '{{range .IPAM.Config}}{{.Subnet}}{{end}}' 2>/dev/null || true)"
[[ -n "${SUBNET}" ]] || die "未找到 docker 网络 ${DOCKER_NETWORK}"
# 静态 IP 从网段第 11 个地址开始（基础设施占用 .2-.9）
SUBNET_BASE="${SUBNET%%/*}"
SUBNET_PREFIX="${SUBNET#*/}"
IFS='.' read -r o1 o2 o3 o4 <<< "${SUBNET_BASE}"
IP_START="${o1}.${o2}.${o3}.11"
ok "docker 网络 ${DOCKER_NETWORK} 网段 ${SUBNET}，静态 IP 起点 ${IP_START}"

docker image inspect "${IMAGE_TAG}" >/dev/null 2>&1 \
  || die "缺少镜像 ${IMAGE_TAG}，请先 docker build -t ${IMAGE_TAG} cloud-provider-adaptor/docker/dev-vm"

[[ -f "${REPO_ROOT}/cloud-provider-adaptor/target/cloud-provider-adaptor.jar" ]] \
  || die "缺少 cloud-provider-adaptor.jar，请先 mvn -B package"
[[ -f "${REPO_ROOT}/cachecloud-web/target/cachecloud-web.war" ]] \
  || die "缺少 cachecloud-web.war，请先 mvn -B package"

# 端口必须空闲：残留的 JVM 会让本次启动失败（且报错很难看懂）
for port in "${CPA_PORT}" "${WEB_PORT}"; do
  if ss -lnt 2>/dev/null | awk '{print $4}' | grep -qE "[:.]${port}$"; then
    die "端口 ${port} 已被占用（可能有残留的适配器/web 进程）：pkill -f 'cloud-provider-adaptor.jar|cachecloud-web.war'"
  fi
done

# 清理上一轮遗留：受管容器 + 云主机登记
# （否则静态 IP 会被旧机器占用，web 侧的注册守卫会以「IP 已被其他在线机器占用」拒绝注册）
docker rm -f $(docker ps -aq --filter "label=cpa.managed=true") >/dev/null 2>&1 || true
mysql_dev cachecloud_open -e "UPDATE machine_info SET available = 0 WHERE available = 1 AND extra_desc LIKE '%cloud-provider-adaptor%';" 2>/dev/null || true
mysql_dev cloud_provider_adaptor -e "UPDATE cloud_vm SET status = 'TERMINATED', target_status = NULL WHERE status <> 'TERMINATED';" 2>/dev/null || true

# ---------------------------------------------------------------------------
step "启动适配器（local profile，docker 厂商）"
# ---------------------------------------------------------------------------
mkdir -p "${LOG_DIR}"
ENCRYPT_KEY="$(openssl rand -base64 32)"
CPA_DB_URL="jdbc:mysql://127.0.0.1:${MYSQL_HOST_PORT}/cloud_provider_adaptor?useUnicode=true&characterEncoding=UTF8&autoReconnect=true&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true"

CPA_CREDENTIAL_ENCRYPT_KEY="${ENCRYPT_KEY}" \
CPA_CLIENT_CACHECLOUD_WEB_SECRET="${CPA_SK}" \
CPA_BOOTSTRAP_SSH_PASSWORD="${SSH_PASSWORD}" \
CPA_DB_URL="${CPA_DB_URL}" \
CPA_DB_USERNAME=cpa \
CPA_DB_PASSWORD=cpa \
  java -jar "${REPO_ROOT}/cloud-provider-adaptor/target/cloud-provider-adaptor.jar" \
    --spring.profiles.active=local \
    --cpa.docker.network="${DOCKER_NETWORK}" \
    --cpa.docker.subnet-cidr="${SUBNET}" \
    --cpa.docker.ip-start="${IP_START}" \
    > "${CPA_LOG}" 2>&1 &
CPA_PID=$!
wait_for_http "${CPA_BASE_URL}/actuator/health" "适配器" 120 || die "适配器启动失败，见 ${CPA_LOG}"

# ---------------------------------------------------------------------------
step "启动 cachecloud-web（local profile）"
# ---------------------------------------------------------------------------
CPA_CLIENT_CACHECLOUD_WEB_SECRET="${CPA_SK}" \
CPA_BASE_URL="${CPA_BASE_URL}" \
  java -jar "${REPO_ROOT}/cachecloud-web/target/cachecloud-web.war" \
    --spring.profiles.active=local \
    --cachecloud.primary.jdbcUrl="jdbc:mysql://127.0.0.1:${MYSQL_HOST_PORT}/cachecloud_open?useUnicode=true&characterEncoding=UTF8&autoReconnect=true&serverTimezone=Asia/Shanghai" \
    --cachecloud.redis.main.port="${REDIS_HOST_PORT}" \
    > "${WEB_LOG}" 2>&1 &
WEB_PID=$!
wait_for_http "${WEB_BASE_URL}/manage/login" "cachecloud-web" 180 || die "cachecloud-web 启动失败，见 ${WEB_LOG}"

# ---------------------------------------------------------------------------
step "校正 dev 资源仓库指向（redis 二进制包）"
# ---------------------------------------------------------------------------
# installRedisOnMachine 拼的是 repository.url + repository.dir + "/" + <name>-make.tar.gz，
# dev 仓库是 nginx 容器（docker/repo → /usr/share/nginx/html），redis 包在 repo/redis/ 下。
mysql_dev cachecloud_open <<'SQL'
UPDATE system_resource SET url = 'http://cpa-dev-repo', dir = '/redis' WHERE type = 1;
SQL
ok "system_resource(type=1) 已指向 http://cpa-dev-repo/redis"

# ---------------------------------------------------------------------------
step "接口自检：providers / credentials / regions"
# ---------------------------------------------------------------------------
PROVIDERS="$(web_get /manage/cloudVm/providers)"
echo "${PROVIDERS}" | head -c 400; echo
PROVIDERS="$(web_get /manage/cloudVm/providers)"
echo "${PROVIDERS}" | grep -q "docker" && ok "providers 含 docker" || fail "providers 未含 docker: ${PROVIDERS}"

CREDS="$(web_get /manage/cloudVm/credentials)"
echo "${CREDS}" | grep -q "local-docker" && ok "credentials 含 local-docker" || fail "credentials 未含 local-docker: ${CREDS}"
CRED_ID="$(echo "${CREDS}" | json_get_optional "data.0.id")"
[[ -n "${CRED_ID}" ]] || die "取不到 local-docker 凭证 id"

REGIONS="$(web_get "/manage/cloudVm/regions?credentialId=${CRED_ID}")"
echo "${REGIONS}" | grep -q '"local"' && ok "regions 含 local" || fail "regions 未含 local: ${REGIONS}"

# ---------------------------------------------------------------------------
step "开通云主机：provision → task → 轮询步骤流"
# ---------------------------------------------------------------------------
PROVISION_BODY="$(cat <<JSON
{"credentialId":${CRED_ID},"regionId":"local","zoneId":"devnet-1","instanceType":"dev-2vcpu-4gb",
 "imageId":"${IMAGE_TAG}","vpcId":"vpc-local","subnetId":"subnet-devnet-1","count":1,
 "namePrefix":"redis-e2e-","useType":0}
JSON
)"
PROVISION_RESP="$(web_post /manage/cloudVm/provision "${PROVISION_BODY}")"
echo "${PROVISION_RESP}"
TASK_ID="$(echo "${PROVISION_RESP}" | json_get_optional "data.taskId")"
[[ -n "${TASK_ID}" ]] || die "provision 未返回 taskId: ${PROVISION_RESP}"

# 任务队列需要显式触发执行（CacheCloud 的 task_queue 无常驻消费者）
web_get "/manage/task/execute?taskId=${TASK_ID}" >/dev/null

DEADLINE=$((SECONDS + TASK_TIMEOUT))
STEP_STATUS=""
while (( SECONDS < DEADLINE )); do
  STEP_STATUS="$(mysql_dev cachecloud_open -e "
    SELECT CONCAT(step_name, ':', status) FROM task_step_flow
    WHERE task_id = ${TASK_ID} ORDER BY order_no;" 2>/dev/null | tr '\n' ' ')"
  echo "  步骤状态: ${STEP_STATUS}"
  # task_step_flow.status 取值（见 TaskStepFlowEnum.TaskFlowStatusEnum）：
  #   0=准备 1=运行中 2=中断 4=成功 5=跳过（sql/3.3.sql 里的注释是旧的，别按它解读）
  if echo "${STEP_STATUS}" | grep -qE ':2'; then
    fail "任务 ${TASK_ID} 有中断步骤: ${STEP_STATUS}"
    break
  fi
  if echo "${STEP_STATUS}" | grep -q "showResult:4"; then
    ok "任务 ${TASK_ID} 全部步骤成功: ${STEP_STATUS}"
    break
  fi
  sleep 3
done
echo "${STEP_STATUS}" | grep -q "showResult:4" || fail "任务 ${TASK_ID} 未在 ${TASK_TIMEOUT}s 内成功: ${STEP_STATUS}"

# ---------------------------------------------------------------------------
step "断言：cloud_vm / 容器 / machine_info"
# ---------------------------------------------------------------------------
# 任务执行完会把 vmIds 写回 task_queue.param，用它精确定位本次创建的虚机（避免误取历史行）
TASK_PARAM="$(mysql_dev cachecloud_open -e "SELECT param FROM task_queue WHERE id = ${TASK_ID};" 2>/dev/null)"
VM_ID="$(echo "${TASK_PARAM}" | json_get_optional "vmIds.0")"
[[ -n "${VM_ID}" ]] || die "任务 ${TASK_ID} 未回写 vmIds: ${TASK_PARAM}"

VM_ROWS="$(mysql_dev cloud_provider_adaptor -e "
  SELECT id, instance_id, private_ip, status, host_pool_status, instance_type
  FROM cloud_vm WHERE id = ${VM_ID};" 2>/dev/null)"
echo "${VM_ROWS}"
VM_IP="$(echo "${VM_ROWS}" | awk 'NR==1{print $3}')"
VM_STATUS="$(echo "${VM_ROWS}" | awk 'NR==1{print $4}')"
[[ "${VM_STATUS}" == "RUNNING" ]] && ok "cloud_vm ${VM_ID} 状态 RUNNING" || fail "cloud_vm ${VM_ID} 状态为 ${VM_STATUS}"
[[ -n "${VM_IP}" ]] && ok "cloud_vm 内网 IP=${VM_IP}" || fail "cloud_vm 缺少内网 IP"

CONTAINER_IPS="$(managed_container_ips)"
echo "${CONTAINER_IPS}"
echo "${CONTAINER_IPS}" | grep -q "${VM_IP}" && ok "容器持有该静态 IP" || fail "未找到持有 ${VM_IP} 的受管容器"

MACHINES="$(mysql_dev cachecloud_open -e "
  SELECT id, ip, rack, mem, cpu, disk, extra_desc FROM machine_info WHERE ip = '${VM_IP}';" 2>/dev/null)"
echo "${MACHINES}"
echo "${MACHINES}" | grep -q "${VM_IP}" && ok "machine_info 已登记该主机" || fail "machine_info 未登记 ${VM_IP}"
echo "${MACHINES}" | grep -q "vmId=" && ok "machine_info.extra_desc 含 vmId" || fail "machine_info.extra_desc 缺少 vmId: ${MACHINES}"

ROOMS="$(mysql_dev cachecloud_open -e "SELECT id, name FROM machine_room WHERE name LIKE 'docker%';" 2>/dev/null)"
echo "${ROOMS}"
[[ -n "${ROOMS}" ]] && ok "已创建机房 docker-devnet-1" || fail "未创建机房"

# SSH 直连（web 侧的 checkSsh 步骤已做过一次，这里独立复核密码一致）
if command -v sshpass >/dev/null 2>&1; then
  sshpass -p "${SSH_PASSWORD}" ssh -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null \
    -o ConnectTimeout=10 "${SSH_USER}@${VM_IP}" 'echo SSH_OK' 2>/dev/null | grep -q SSH_OK \
    && ok "SSH 以 ${SSH_USER} 登录成功" || fail "SSH 登录失败: ${SSH_USER}@${VM_IP}"
else
  log "未安装 sshpass，跳过 SSH 直连复核（web 任务里的 checkSsh 步骤已覆盖）"
fi

# ---------------------------------------------------------------------------
step "释放云主机：release → task → 轮询步骤流"
# ---------------------------------------------------------------------------
RELEASE_RESP="$(web_post /manage/cloudVm/release "{\"vmIds\":[${VM_ID}],\"force\":true}")"
echo "${RELEASE_RESP}"
RELEASE_TASK_ID="$(echo "${RELEASE_RESP}" | json_get_optional "data.taskId")"
[[ -n "${RELEASE_TASK_ID}" ]] || die "release 未返回 taskId: ${RELEASE_RESP}"
web_get "/manage/task/execute?taskId=${RELEASE_TASK_ID}" >/dev/null

DEADLINE=$((SECONDS + TASK_TIMEOUT))
RELEASE_STATUS=""
while (( SECONDS < DEADLINE )); do
  RELEASE_STATUS="$(mysql_dev cachecloud_open -e "
    SELECT CONCAT(step_name, ':', status) FROM task_step_flow
    WHERE task_id = ${RELEASE_TASK_ID} ORDER BY order_no;" 2>/dev/null | tr '\n' ' ')"
  echo "  步骤状态: ${RELEASE_STATUS}"
  if echo "${RELEASE_STATUS}" | grep -qE ':2'; then
    fail "释放任务 ${RELEASE_TASK_ID} 有中断步骤: ${RELEASE_STATUS}"
    break
  fi
  if echo "${RELEASE_STATUS}" | grep -q "showResult:4"; then
    ok "释放任务 ${RELEASE_TASK_ID} 全部步骤成功"
    break
  fi
  sleep 3
done

sleep 3
REMAIN_IPS="$(managed_container_ips)"
echo "${REMAIN_IPS}"
echo "${REMAIN_IPS}" | grep -q "${VM_IP}" && fail "本次创建的容器仍在: ${REMAIN_IPS}" || ok "本次创建的容器已清理"

VM_FINAL="$(mysql_dev cloud_provider_adaptor -e "
  SELECT status FROM cloud_vm WHERE id = ${VM_ID};" 2>/dev/null)"
[[ "${VM_FINAL}" == "TERMINATED" ]] && ok "cloud_vm ${VM_ID} 已 TERMINATED" || fail "cloud_vm ${VM_ID} 状态为 ${VM_FINAL}"

# ---------------------------------------------------------------------------
echo
if (( FAILURES == 0 )); then
  echo "===== e2e 全绿（${STEP_NO} 个步骤）====="
  exit 0
else
  echo "===== e2e 失败 ${FAILURES} 项 ====="
  exit 1
fi

#!/usr/bin/env bash
# 本地 Docker 模式端到端生命周期验证脚本（M2.7）
# 用法: CPA_AK=cachecloud-web CPA_SK=<密钥> bash cloud-provider-adaptor/script/local-loop.sh
# 覆盖：状态检查 -> 估算 -> 批量创建(2台) -> 轮询+SSH探活 -> 关机/开机(IP不变)/重启 ->
#       主机池REGISTERED防误删(409) -> 强制销毁 -> 释放IP复用 -> sync -> reset 清理
set -euo pipefail

BASE_URL="${BASE_URL:-http://127.0.0.1:8081}"
CPA_AK="${CPA_AK:-cachecloud-web}"
CPA_SK="${CPA_SK:?请通过环境变量 CPA_SK 传入调用方 HMAC 密钥}"
IMAGE_ID="${IMAGE_ID:-cpa-dev-vm:ubuntu-22.04}"
INSTANCE_TYPE="${INSTANCE_TYPE:-dev-2vcpu-4gb}"
POLL_TIMEOUT_SEC="${POLL_TIMEOUT_SEC:-45}"

LAST_STATUS=""
LAST_BODY=""
REQ_TMP=""
cleanup() {
  if [ -n "$REQ_TMP" ] && [ -f "$REQ_TMP" ]; then
    rm -f "$REQ_TMP"
  fi
}
trap cleanup EXIT

cpa_req() {
  local method="$1"
  local path_q="$2"
  local body="${3:-}"
  local path_only="${path_q%%\?*}"
  local ts nonce body_hash sig

  ts="$(date +%s)"
  nonce="$(cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen)"
  body_hash="$(printf '%s' "$body" | openssl dgst -sha256 -hex | awk '{print $NF}')"
  sig="$(printf '%s\n%s\n%s\n%s\n%s' "$method" "$path_only" "$ts" "$nonce" "$body_hash" | openssl dgst -sha256 -hmac "$CPA_SK" -binary | base64)"

  REQ_TMP="$(mktemp)"
  local args=(
    -s -o "$REQ_TMP" -w '%{http_code}'
    -X "$method"
    "$BASE_URL$path_q"
    -H "X-CPA-Access-Key: $CPA_AK"
    -H "X-CPA-Timestamp: $ts"
    -H "X-CPA-Nonce: $nonce"
    -H "X-CPA-Signature: $sig"
  )
  if [ -n "$body" ]; then
    args+=(-H 'Content-Type: application/json' -d "$body")
  fi
  LAST_STATUS="$(curl "${args[@]}")"
  LAST_BODY="$(cat "$REQ_TMP")"
  rm -f "$REQ_TMP"
  REQ_TMP=""
}

assert_status() {
  local expected="$1"
  local label="$2"
  if [ "$LAST_STATUS" != "$expected" ]; then
    echo "[FAIL] $label: 期望 HTTP $expected，实际 $LAST_STATUS; body=$LAST_BODY" >&2
    exit 1
  fi
}

json_get() {
  local expr="$1"
  python3 -c '
import json, sys
data = json.load(sys.stdin)
cur = data
for part in sys.argv[1].split("."):
    if part.isdigit():
        cur = cur[int(part)]
    else:
        cur = cur[part]
print("" if cur is None else cur)
' "$expr" <<< "$LAST_BODY"
}

wait_op() {
  local op_id="$1"
  local label="$2"
  local deadline=$(( $(date +%s) + POLL_TIMEOUT_SEC ))
  while true; do
    cpa_req GET "/v1/operations/$op_id"
    assert_status 200 "poll $label (op=$op_id)"
    local st
    st="$(json_get data.status)"
    if [ "$st" = "SUCCESS" ]; then
      echo "[OK] $label 完成: opId=$op_id"
      return 0
    fi
    if [ "$st" = "FAILED" ]; then
      echo "[FAIL] $label 失败: body=$LAST_BODY" >&2
      exit 1
    fi
    if [ "$(date +%s)" -ge "$deadline" ]; then
      echo "[FAIL] $label 轮询超时(${POLL_TIMEOUT_SEC}s): body=$LAST_BODY" >&2
      exit 1
    fi
    sleep 1
  done
}

echo "=== 1. 检查本地 Docker 环境并清理残留 ==="
cpa_req GET "/v1/local/status"
assert_status 200 "GET /v1/local/status"
cpa_req POST "/v1/local/reset"
assert_status 200 "POST /v1/local/reset (pre-clean)"

echo "=== 2. 查找 local-docker 凭证 ==="
cpa_req GET "/v1/credentials?providerCode=docker"
assert_status 200 "GET /v1/credentials?providerCode=docker"
CRED_ID="$(python3 -c '
import json, sys
items = json.load(sys.stdin)["data"]["items"]
for item in items:
    if item.get("name") == "local-docker":
        print(item["id"])
        sys.exit(0)
if items:
    print(items[0]["id"])
    sys.exit(0)
sys.exit(1)
' <<< "$LAST_BODY")"
echo "[OK] local-docker credentialId=$CRED_ID"

echo "=== 3. 调用 POST /v1/vms/estimate (无副作用) ==="
cpa_req POST "/v1/vms/estimate" "{\"credentialId\":$CRED_ID,\"regionId\":\"local\",\"vpcId\":\"vpc-local\",\"subnetId\":\"subnet-devnet\",\"instanceType\":\"$INSTANCE_TYPE\",\"imageId\":\"$IMAGE_ID\",\"count\":2}"
assert_status 200 "POST /v1/vms/estimate"
EST_SPEC="$(json_get data.spec.instanceType)"
[ "$EST_SPEC" = "$INSTANCE_TYPE" ] || { echo "[FAIL] estimate spec=$EST_SPEC" >&2; exit 1; }
echo "[OK] estimate 校验通过: spec=$EST_SPEC"

echo "=== 4. 批量创建 2 台本地容器云主机 ==="
cpa_req POST "/v1/vms" "{\"credentialId\":$CRED_ID,\"regionId\":\"local\",\"vpcId\":\"vpc-local\",\"subnetId\":\"subnet-devnet\",\"instanceType\":\"$INSTANCE_TYPE\",\"imageId\":\"$IMAGE_ID\",\"count\":2,\"namePrefix\":\"loop-node-\",\"chargeType\":\"PostPaid\"}"
assert_status 202 "POST /v1/vms (count=2)"
CREATE_OP_ID="$(json_get data.id)"
VM1_ID="$(json_get data.vmIds.0)"
VM2_ID="$(json_get data.vmIds.1)"
echo "[OK] 已提交批量创建: opId=$CREATE_OP_ID, vmIds=[$VM1_ID, $VM2_ID]"

wait_op "$CREATE_OP_ID" "批量创建 2 台 VM"

cpa_req GET "/v1/vms/$VM1_ID"
assert_status 200 "GET /v1/vms/$VM1_ID"
VM1_IP="$(json_get data.privateIp)"
VM1_ST="$(json_get data.status)"
[ "$VM1_ST" = "RUNNING" ] || { echo "[FAIL] VM1 status=$VM1_ST" >&2; exit 1; }

cpa_req GET "/v1/vms/$VM2_ID"
assert_status 200 "GET /v1/vms/$VM2_ID"
VM2_IP="$(json_get data.privateIp)"
VM2_ST="$(json_get data.status)"
[ "$VM2_ST" = "RUNNING" ] || { echo "[FAIL] VM2 status=$VM2_ST" >&2; exit 1; }
[ "$VM1_IP" != "$VM2_IP" ] || { echo "[FAIL] VM1 与 VM2 分配到相同 IP: $VM1_IP" >&2; exit 1; }
echo "[OK] 两台 VM 已 RUNNING: VM1=$VM1_ID($VM1_IP), VM2=$VM2_ID($VM2_IP)"

echo "=== 5. 验证按 IP 查询与 TCP 22 端口连通 ==="
cpa_req GET "/v1/vms/by-ip/$VM1_IP"
assert_status 200 "GET /v1/vms/by-ip/$VM1_IP"
[ "$(json_get data.id)" = "$VM1_ID" ] || { echo "[FAIL] by-ip 返回 ID 不匹配: $LAST_BODY" >&2; exit 1; }
python3 - "$VM1_IP" "$VM2_IP" <<'PY'
import socket, sys
for ip in sys.argv[1:]:
    with socket.create_connection((ip, 22), timeout=3):
        pass
print("[OK] 两台 VM 的 SSH 22 端口均已连通")
PY

echo "=== 6. 验证关机/开机保持静态 IP 与重启即时完成 ==="
cpa_req POST "/v1/vms/$VM1_ID/stop" '{"force":false}'
assert_status 202 "POST /v1/vms/$VM1_ID/stop"
wait_op "$(json_get data.id)" "关机 VM1"

cpa_req GET "/v1/vms/$VM1_ID"
assert_status 200 "GET /v1/vms/$VM1_ID after stop"
[ "$(json_get data.status)" = "STOPPED" ] || { echo "[FAIL] 关机后状态非 STOPPED: $LAST_BODY" >&2; exit 1; }

cpa_req POST "/v1/vms/$VM1_ID/start"
assert_status 202 "POST /v1/vms/$VM1_ID/start"
wait_op "$(json_get data.id)" "开机 VM1"

cpa_req GET "/v1/vms/$VM1_ID"
assert_status 200 "GET /v1/vms/$VM1_ID after start"
VM1_IP_AFTER="$(json_get data.privateIp)"
[ "$(json_get data.status)" = "RUNNING" ] || { echo "[FAIL] 开机后状态非 RUNNING: $LAST_BODY" >&2; exit 1; }
[ "$VM1_IP_AFTER" = "$VM1_IP" ] || { echo "[FAIL] 开机后静态 IP 变更: before=$VM1_IP after=$VM1_IP_AFTER" >&2; exit 1; }
echo "[OK] 关机/开机后静态 IP 保持不变: $VM1_IP_AFTER"

cpa_req POST "/v1/vms/$VM1_ID/reboot" '{"force":false}'
assert_status 202 "POST /v1/vms/$VM1_ID/reboot"
[ "$(json_get data.status)" = "SUCCESS" ] || { echo "[FAIL] reboot 应即时返回 SUCCESS: $LAST_BODY" >&2; exit 1; }
echo "[OK] 重启操作即时返回 SUCCESS"

echo "=== 7. 验证主机池 REGISTERED 保护与强制销毁 ==="
cpa_req PUT "/v1/vms/$VM1_ID/host-pool" '{"status":"REGISTERED"}'
assert_status 200 "PUT /v1/vms/$VM1_ID/host-pool REGISTERED"
[ "$(json_get data.hostPoolStatus)" = "REGISTERED" ] || { echo "[FAIL] hostPoolStatus 未更新: $LAST_BODY" >&2; exit 1; }

cpa_req POST "/v1/vms/$VM1_ID/delete" '{"force":false}'
assert_status 409 "POST /v1/vms/$VM1_ID/delete without force"
echo "[OK] REGISTERED 主机未传 force 被正确拦截 (409 CONFLICT)"

cpa_req POST "/v1/vms/$VM1_ID/delete" '{"force":true,"releaseDisks":true}'
assert_status 202 "POST /v1/vms/$VM1_ID/delete with force=true"
wait_op "$(json_get data.id)" "强制销毁 VM1"

cpa_req GET "/v1/vms/$VM1_ID"
assert_status 200 "GET /v1/vms/$VM1_ID after delete"
[ "$(json_get data.status)" = "TERMINATED" ] || { echo "[FAIL] 销毁后状态非 TERMINATED: $LAST_BODY" >&2; exit 1; }
[ "$(json_get data.hostPoolStatus)" = "REMOVED" ] || { echo "[FAIL] 强制销毁后 hostPoolStatus 非 REMOVED: $LAST_BODY" >&2; exit 1; }
echo "[OK] VM1 已销毁且 hostPoolStatus=REMOVED"

echo "=== 8. 验证释放的静态 IP 可被新 VM 复用 ==="
cpa_req POST "/v1/vms" "{\"credentialId\":$CRED_ID,\"regionId\":\"local\",\"vpcId\":\"vpc-local\",\"subnetId\":\"subnet-devnet\",\"instanceType\":\"$INSTANCE_TYPE\",\"imageId\":\"$IMAGE_ID\",\"count\":1,\"namePrefix\":\"reuse-node-\",\"chargeType\":\"PostPaid\"}"
assert_status 202 "POST /v1/vms (IP reuse)"
REUSE_OP_ID="$(json_get data.id)"
VM3_ID="$(json_get data.vmIds.0)"
wait_op "$REUSE_OP_ID" "创建 VM3 验证 IP 复用"

cpa_req GET "/v1/vms/$VM3_ID"
assert_status 200 "GET /v1/vms/$VM3_ID"
VM3_IP="$(json_get data.privateIp)"
[ "$VM3_IP" = "$VM1_IP" ] || { echo "[FAIL] 期望复用 IP $VM1_IP，实际分配 $VM3_IP" >&2; exit 1; }
echo "[OK] 新 VM3($VM3_ID) 成功复用已释放静态 IP: $VM3_IP"

echo "=== 9. 验证 POST /v1/vms/sync 与清理 ==="
cpa_req POST "/v1/vms/sync" "{\"credentialId\":$CRED_ID,\"regionId\":\"local\"}"
assert_status 200 "POST /v1/vms/sync"
echo "[OK] sync 结果: $LAST_BODY"

cpa_req POST "/v1/local/reset"
assert_status 200 "POST /v1/local/reset (post-clean)"
cpa_req GET "/v1/local/status"
assert_status 200 "GET /v1/local/status after reset"
[ "$(json_get data.managedContainers)" = "0" ] || { echo "[FAIL] reset 后仍有残留托管容器: $LAST_BODY" >&2; exit 1; }
echo "[OK] local-loop 端到端验证全部通过且已清理完毕！"

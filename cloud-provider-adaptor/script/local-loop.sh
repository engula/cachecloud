#!/usr/bin/env bash
# 本地 Docker + Mock 全特性端到端回归脚本（M4.8，兼容 M2.7）
# 用法: CPA_AK=cachecloud-web CPA_SK=<密钥> bash cloud-provider-adaptor/script/local-loop.sh
# 覆盖：
#   1. 本地 Docker 状态与清理、Swagger /v2/api-docs 校验
#   2. local-docker 凭证验证；若 mock 厂商启用，遍历全部 4 种认证模式（AK_SK/STS_TOKEN/ASSUME_ROLE/RUNTIME_IDENTITY）、
#      422 校验失败、409 重复/过期、assume-role-template(sts:ExternalId)、reset 与删除
#   3. VPC/子网 sync 纳管 (managed=0) 及删除纳管资源 409 防护
#   4. 规格目录与价格表热加载、运行期 launch-settings 保存与违规拦截、ZonePlan 跨可用区主从估算
#   5. 批量创建(2台 PRIMARY+REPLICA) + 长轮询 waitSeconds=30 / 上限拦截 waitSeconds=31 (400)
#   6. SSH 22 端口连通、关机/开机保持静态 IP、重启即时成功
#   7. 主机池 REGISTERED 防误删 (409) -> 强制销毁 -> 静态 IP 复用 -> sync -> reset 清理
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

wait_op_long() {
  local op_id="$1"
  local label="$2"
  local deadline=$(( $(date +%s) + POLL_TIMEOUT_SEC ))
  while true; do
    cpa_req GET "/v1/operations/$op_id?waitSeconds=30"
    assert_status 200 "long-poll $label (op=$op_id)"
    local st
    st="$(json_get data.status)"
    if [ "$st" = "SUCCESS" ]; then
      echo "[OK] $label 完成(长轮询): opId=$op_id"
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
  done
}

echo "=== 1. 检查本地 Docker 环境并清理残留 ==="
cpa_req GET "/v1/local/status"
assert_status 200 "GET /v1/local/status"
cpa_req POST "/v1/local/reset"
assert_status 200 "POST /v1/local/reset (pre-clean)"

echo "=== 2. 校验 Swagger /v2/api-docs 端点覆盖 ==="
SWAGGER_JSON="$(curl -fsS "$BASE_URL/v2/api-docs")"
python3 - <<'PY' "$SWAGGER_JSON"
import json, sys
doc = json.loads(sys.argv[1])
paths = set(doc.get("paths", {}).keys())
required = {
    "/v1/credentials",
    "/v1/credentials/{id}/verify",
    "/v1/credentials/{id}/reset",
    "/v1/credentials/{id}/assume-role-template",
    "/v1/launch-settings",
    "/v1/prices/reload",
    "/v1/vpcs",
    "/v1/vpcs/sync",
    "/v1/subnets",
    "/v1/subnets/sync",
    "/v1/vms",
    "/v1/vms/estimate",
    "/v1/operations",
    "/v1/operations/{id}",
}
missing = sorted(required - paths)
assert not missing, f"Swagger 缺失路径: {missing}"
print(f"[OK] Swagger /v2/api-docs 覆盖 {len(paths)} 个路径，核心 /v1 端点完整")
PY

echo "=== 3. 查找并验证 local-docker 凭证 ==="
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
cpa_req POST "/v1/credentials/$CRED_ID/verify"
assert_status 200 "POST /v1/credentials/$CRED_ID/verify"
[ "$(json_get data.ok)" = "True" ] || { echo "[FAIL] local-docker verify 无效: $LAST_BODY" >&2; exit 1; }
echo "[OK] local-docker credentialId=$CRED_ID, verify ok=True"

echo "=== 4. 若 mock 厂商已启用，验证 4 类凭证认证模式、422/409、模板与重置 ==="
cpa_req GET "/v1/providers"
assert_status 200 "GET /v1/providers"
MOCK_ENABLED="$(python3 -c '
import json, sys
items = json.load(sys.stdin)["data"]
print("1" if any(p.get("code") == "mock" for p in items) else "0")
' <<< "$LAST_BODY")"
if [ "$MOCK_ENABLED" = "1" ]; then
  SUFFIX="$(date +%s)"
  MOCK_IDS=()

  # 4a. AK_SK + 重复指纹 409 + 无效验签 422
  cpa_req POST "/v1/credentials" "{\"name\":\"loop-ak-$SUFFIX\",\"providerCode\":\"mock\",\"authType\":\"AK_SK\",\"accessKeyId\":\"TESTAK$SUFFIX\",\"accessKeySecret\":\"test-vector-sk-$SUFFIX\"}"
  assert_status 200 "create mock AK_SK"
  ID_AK="$(json_get data.id)"
  MOCK_IDS+=("$ID_AK")

  cpa_req POST "/v1/credentials" "{\"name\":\"loop-ak-dup-$SUFFIX\",\"providerCode\":\"mock\",\"authType\":\"AK_SK\",\"accessKeyId\":\"TESTAK$SUFFIX\",\"accessKeySecret\":\"test-vector-sk-$SUFFIX\"}"
  assert_status 409 "duplicate mock AK_SK -> 409"

  cpa_req POST "/v1/credentials" "{\"name\":\"loop-bad-$SUFFIX\",\"providerCode\":\"mock\",\"authType\":\"AK_SK\",\"accessKeyId\":\"INVALID_VERIFY\",\"accessKeySecret\":\"test-vector-bad\"}"
  assert_status 422 "invalid verify -> 422 PROVIDER_ERROR"
  [ "$(json_get code)" = "PROVIDER_ERROR" ] || { echo "[FAIL] 期望 PROVIDER_ERROR: $LAST_BODY" >&2; exit 1; }
  [ "$(json_get data.providerErrorCode)" = "InvalidClientTokenId" ] || { echo "[FAIL] 期望 InvalidClientTokenId: $LAST_BODY" >&2; exit 1; }

  # 4b. STS_TOKEN（有效 + 过去时间创建400 + 到期后使用409 CREDENTIAL_EXPIRED）
  FUTURE_ISO="$(python3 -c 'import datetime; print((datetime.datetime.now(datetime.timezone.utc)+datetime.timedelta(hours=2)).strftime("%Y-%m-%dT%H:%M:%SZ"))')"
  PAST_ISO="$(python3 -c 'import datetime; print((datetime.datetime.now(datetime.timezone.utc)-datetime.timedelta(minutes=5)).strftime("%Y-%m-%dT%H:%M:%SZ"))')"
  SHORT_ISO="$(python3 -c 'import datetime; print((datetime.datetime.now(datetime.timezone.utc)+datetime.timedelta(seconds=2)).strftime("%Y-%m-%dT%H:%M:%SZ"))')"
  cpa_req POST "/v1/credentials" "{\"name\":\"loop-sts-$SUFFIX\",\"providerCode\":\"mock\",\"authType\":\"STS_TOKEN\",\"accessKeyId\":\"TESTSTS$SUFFIX\",\"accessKeySecret\":\"test-vector-sts-sk\",\"securityToken\":\"test-vector-token\",\"tokenExpiration\":\"$FUTURE_ISO\"}"
  assert_status 200 "create mock STS_TOKEN"
  MOCK_IDS+=("$(json_get data.id)")

  cpa_req POST "/v1/credentials" "{\"name\":\"loop-sts-past-$SUFFIX\",\"providerCode\":\"mock\",\"authType\":\"STS_TOKEN\",\"accessKeyId\":\"TESTSTSP$SUFFIX\",\"accessKeySecret\":\"test-vector-sts-sk\",\"securityToken\":\"test-vector-token\",\"tokenExpiration\":\"$PAST_ISO\"}"
  assert_status 400 "past STS_TOKEN on create -> 400 INVALID_PARAM"

  cpa_req POST "/v1/credentials" "{\"name\":\"loop-sts-exp-$SUFFIX\",\"providerCode\":\"mock\",\"authType\":\"STS_TOKEN\",\"accessKeyId\":\"TESTSTSE$SUFFIX\",\"accessKeySecret\":\"test-vector-sts-sk\",\"securityToken\":\"test-vector-token\",\"tokenExpiration\":\"$SHORT_ISO\"}"
  assert_status 200 "create short-lived STS_TOKEN"
  ID_STS_EXP="$(json_get data.id)"
  MOCK_IDS+=("$ID_STS_EXP")
  sleep 3
  cpa_req GET "/v1/credentials/$ID_STS_EXP/regions"
  assert_status 409 "expired STS_TOKEN on use -> 409 CREDENTIAL_EXPIRED"
  [ "$(json_get code)" = "CREDENTIAL_EXPIRED" ] || { echo "[FAIL] 期望 CREDENTIAL_EXPIRED: $LAST_BODY" >&2; exit 1; }

  # 4c. ASSUME_ROLE + externalId 生成 + assume-role-template + reset
  cpa_req POST "/v1/credentials" "{\"name\":\"loop-role-$SUFFIX\",\"providerCode\":\"mock\",\"authType\":\"ASSUME_ROLE\",\"roleArn\":\"arn:aws:iam::123456789012:role/CacheCloudTest\",\"baseSource\":\"RUNTIME\"}"
  assert_status 200 "create mock ASSUME_ROLE"
  ID_ROLE="$(json_get data.id)"
  GEN_EXT="$(json_get data.externalId)"
  [ -n "$GEN_EXT" ] || { echo "[FAIL] ASSUME_ROLE 未返回 externalId: $LAST_BODY" >&2; exit 1; }
  MOCK_IDS+=("$ID_ROLE")

  cpa_req GET "/v1/credentials/$ID_ROLE/assume-role-template"
  assert_status 200 "GET assume-role-template"
  python3 -c '
import json, sys
tpl = json.load(sys.stdin)["data"]
trust_str = json.dumps(tpl.get("trustPolicy", {}))
assert "sts:ExternalId" in trust_str, f"trustPolicy 缺少 sts:ExternalId: {tpl}"
' <<< "$LAST_BODY"

  cpa_req POST "/v1/credentials/$ID_ROLE/reset"
  assert_status 200 "POST /v1/credentials/$ID_ROLE/reset"
  cpa_req GET "/v1/credentials/$ID_ROLE"
  assert_status 200 "GET /v1/credentials/$ID_ROLE after reset"
  [ "$(json_get data.status)" = "1" ] || { echo "[FAIL] reset 后状态异常: $LAST_BODY" >&2; exit 1; }
  python3 -c '
import json, sys
d = json.load(sys.stdin)["data"]
assert "***" in (d.get("roleArnMasked") or ""), f"roleArn 未脱敏: {d}"
assert "****" in (d.get("externalIdMasked") or ""), f"externalId 未脱敏: {d}"
' <<< "$LAST_BODY"

  # 4d. RUNTIME_IDENTITY
  cpa_req POST "/v1/credentials" "{\"name\":\"loop-rt-$SUFFIX\",\"providerCode\":\"mock\",\"authType\":\"RUNTIME_IDENTITY\"}"
  assert_status 200 "create mock RUNTIME_IDENTITY"
  MOCK_IDS+=("$(json_get data.id)")

  for mid in "${MOCK_IDS[@]}"; do
    cpa_req DELETE "/v1/credentials/$mid"
    assert_status 200 "cleanup mock credential $mid"
  done
  echo "[OK] Mock 四类凭证认证、422/409、assume-role-template、reset 与清理全部通过"
else
  echo "[SKIP] mock 厂商未启用，跳过四类凭证矩阵验证"
fi

echo "=== 5. 验证 VPC / 子网同步纳管与 managed=0 删除保护 ==="
cpa_req POST "/v1/vpcs/sync" "{\"credentialId\":$CRED_ID,\"regionId\":\"local\"}"
assert_status 200 "POST /v1/vpcs/sync"
cpa_req GET "/v1/vpcs?credentialId=$CRED_ID&regionId=local"
assert_status 200 "GET /v1/vpcs"
VPC_ROW_ID="$(python3 -c '
import json, sys
items = json.load(sys.stdin)["data"]["items"]
for item in items:
    if item.get("vpcId") == "vpc-local":
        print(item["id"])
        sys.exit(0)
sys.exit(1)
' <<< "$LAST_BODY")"
cpa_req DELETE "/v1/vpcs/$VPC_ROW_ID"
assert_status 409 "DELETE adopted vpc (managed=0) -> 409"

cpa_req POST "/v1/subnets/sync" "{\"credentialId\":$CRED_ID,\"regionId\":\"local\",\"vpcId\":\"vpc-local\"}"
assert_status 200 "POST /v1/subnets/sync"
echo "[OK] VPC/子网同步纳管通过，删除纳管 VPC 被 409 拦截 (vpcRowId=$VPC_ROW_ID)"

echo "=== 6. 验证规格目录、价格表热加载、运行期 launch-settings 与违规校验 ==="
cpa_req GET "/v1/credentials/$CRED_ID/regions/local/specs"
assert_status 200 "GET specs"
python3 - <<'PY' "$LAST_BODY"
import json, sys
items = json.loads(sys.argv[1])["data"]
by_type = {i["instanceType"]: i for i in items}
assert "dev-1vcpu-2gb" in by_type and not by_type["dev-1vcpu-2gb"]["eligible"], "dev-1vcpu-2gb 应被判定为不合规"
assert "dev-2vcpu-4gb" in by_type and by_type["dev-2vcpu-4gb"]["eligible"], "dev-2vcpu-4gb 应为合规机型"
print(f"[OK] 规格目录校验通过: total={len(items)}, dev-2vcpu-4gb hourlyPrice={by_type['dev-2vcpu-4gb'].get('hourlyPrice')}")
PY

cpa_req POST "/v1/prices/reload"
assert_status 200 "POST /v1/prices/reload"

cpa_req PUT "/v1/launch-settings" "{\"credentialId\":$CRED_ID,\"regionId\":\"local\",\"roleScope\":\"DEFAULT\",\"instanceType\":\"dev-1vcpu-2gb\",\"imageId\":\"$IMAGE_ID\",\"zoneId\":\"devnet-1\",\"subnetId\":\"subnet-devnet-1\"}"
assert_status 400 "PUT /v1/launch-settings below-floor -> 400"

cpa_req PUT "/v1/launch-settings" "{\"credentialId\":$CRED_ID,\"regionId\":\"local\",\"roleScope\":\"DEFAULT\",\"instanceType\":\"$INSTANCE_TYPE\",\"imageId\":\"$IMAGE_ID\",\"zoneId\":\"devnet-1\",\"subnetId\":\"subnet-devnet-1\",\"systemDiskGb\":40,\"dataDiskGb\":0,\"chargeType\":\"PostPaid\"}"
assert_status 200 "PUT /v1/launch-settings valid"

cpa_req GET "/v1/launch-settings?credentialId=$CRED_ID&regionId=local&roleScope=DEFAULT"
assert_status 200 "GET /v1/launch-settings"
[ "$(json_get data.effective.instanceType)" = "$INSTANCE_TYPE" ] || { echo "[FAIL] launch-settings effective 未生效: $LAST_BODY" >&2; exit 1; }
echo "[OK] 运行期 launch-settings 热更新生效且违规机型被 400 拦截"

echo "=== 7. 验证 ZonePlan 主从跨区估算与不合规机型拒绝 ==="
ZONE_PLAN_BODY="{\"credentialId\":$CRED_ID,\"regionId\":\"local\",\"vpcId\":\"vpc-local\",\"instanceType\":\"$INSTANCE_TYPE\",\"imageId\":\"$IMAGE_ID\",\"count\":2,\"namePrefix\":\"loop-node-\",\"chargeType\":\"PostPaid\",\"affinityGroup\":\"loop-aff\",\"zonePlan\":{\"primaryZoneId\":\"devnet-1\",\"primarySubnetId\":\"subnet-devnet-1\",\"replicaZoneIds\":[\"devnet-2\"],\"replicaSubnetIds\":[\"subnet-devnet-2\"],\"replicasPerPrimary\":1,\"affinityMode\":\"STRICT_ROLE_ZONE\"}}"

cpa_req POST "/v1/vms/estimate" "{\"credentialId\":$CRED_ID,\"regionId\":\"local\",\"vpcId\":\"vpc-local\",\"subnetId\":\"subnet-devnet-1\",\"instanceType\":\"dev-1vcpu-2gb\",\"imageId\":\"$IMAGE_ID\",\"count\":1}"
assert_status 400 "POST /v1/vms/estimate below-floor -> 400"

cpa_req POST "/v1/vms/estimate" "$ZONE_PLAN_BODY"
assert_status 200 "POST /v1/vms/estimate with zonePlan"
python3 - <<'PY' "$LAST_BODY"
import json, sys
d = json.loads(sys.argv[1])["data"]
assigns = d["zoneAssignments"]
assert len(assigns) == 2, f"期望 2 个槽位: {assigns}"
roles = [(a["zoneId"], a["placementRole"]) for a in assigns]
assert ("devnet-1", "PRIMARY") in roles and ("devnet-2", "REPLICA") in roles, f"槽位角色异常: {roles}"
assert d.get("projectedMonthlyCost") is not None, f"缺少 projectedMonthlyCost: {d}"
print(f"[OK] ZonePlan estimate 通过: roles={roles}, projectedMonthlyCost={d['projectedMonthlyCost']}")
PY

echo "=== 8. 批量创建 2 台主从跨区 VM 并验证长轮询 (waitSeconds=30 / 31->400) ==="
cpa_req POST "/v1/vms" "$ZONE_PLAN_BODY"
assert_status 202 "POST /v1/vms (count=2, zonePlan)"
CREATE_OP_ID="$(json_get data.id)"
VM1_ID="$(json_get data.vmIds.0)"
VM2_ID="$(json_get data.vmIds.1)"
echo "[OK] 已提交批量创建: opId=$CREATE_OP_ID, vmIds=[$VM1_ID, $VM2_ID]"

cpa_req GET "/v1/operations/$CREATE_OP_ID?waitSeconds=31"
assert_status 400 "GET /v1/operations/$CREATE_OP_ID?waitSeconds=31 -> 400"

wait_op_long "$CREATE_OP_ID" "批量创建 2 台 VM"

cpa_req GET "/v1/vms/$VM1_ID"
assert_status 200 "GET /v1/vms/$VM1_ID"
VM1_IP="$(json_get data.privateIp)"
VM1_ST="$(json_get data.status)"
VM1_ZONE="$(json_get data.zoneId)"
VM1_ROLE="$(json_get data.placementRole)"
[ "$VM1_ST" = "RUNNING" ] || { echo "[FAIL] VM1 status=$VM1_ST" >&2; exit 1; }

cpa_req GET "/v1/vms/$VM2_ID"
assert_status 200 "GET /v1/vms/$VM2_ID"
VM2_IP="$(json_get data.privateIp)"
VM2_ST="$(json_get data.status)"
VM2_ZONE="$(json_get data.zoneId)"
VM2_ROLE="$(json_get data.placementRole)"
[ "$VM2_ST" = "RUNNING" ] || { echo "[FAIL] VM2 status=$VM2_ST" >&2; exit 1; }
[ "$VM1_IP" != "$VM2_IP" ] || { echo "[FAIL] VM1 与 VM2 分配到相同 IP: $VM1_IP" >&2; exit 1; }
[ "$VM1_ZONE" != "$VM2_ZONE" ] || { echo "[FAIL] 主从应跨可用区: VM1=$VM1_ZONE, VM2=$VM2_ZONE" >&2; exit 1; }
echo "[OK] 两台 VM 已 RUNNING: VM1=$VM1_ID($VM1_IP,$VM1_ZONE,$VM1_ROLE), VM2=$VM2_ID($VM2_IP,$VM2_ZONE,$VM2_ROLE)"

echo "=== 9. 验证按 IP 查询与 TCP 22 端口连通 ==="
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

echo "=== 10. 验证关机/开机保持静态 IP 与重启即时完成 ==="
cpa_req POST "/v1/vms/$VM1_ID/stop" '{"force":false}'
assert_status 202 "POST /v1/vms/$VM1_ID/stop"
wait_op_long "$(json_get data.id)" "关机 VM1"

cpa_req GET "/v1/vms/$VM1_ID"
assert_status 200 "GET /v1/vms/$VM1_ID after stop"
[ "$(json_get data.status)" = "STOPPED" ] || { echo "[FAIL] 关机后状态非 STOPPED: $LAST_BODY" >&2; exit 1; }

cpa_req POST "/v1/vms/$VM1_ID/start"
assert_status 202 "POST /v1/vms/$VM1_ID/start"
wait_op_long "$(json_get data.id)" "开机 VM1"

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

echo "=== 11. 验证主机池 REGISTERED 保护与强制销毁 ==="
cpa_req PUT "/v1/vms/$VM1_ID/host-pool" '{"status":"REGISTERED"}'
assert_status 200 "PUT /v1/vms/$VM1_ID/host-pool REGISTERED"
[ "$(json_get data.hostPoolStatus)" = "REGISTERED" ] || { echo "[FAIL] hostPoolStatus 未更新: $LAST_BODY" >&2; exit 1; }

cpa_req POST "/v1/vms/$VM1_ID/delete" '{"force":false}'
assert_status 409 "POST /v1/vms/$VM1_ID/delete without force"
echo "[OK] REGISTERED 主机未传 force 被正确拦截 (409 CONFLICT)"

cpa_req POST "/v1/vms/$VM1_ID/delete" '{"force":true,"releaseDisks":true}'
assert_status 202 "POST /v1/vms/$VM1_ID/delete with force=true"
wait_op_long "$(json_get data.id)" "强制销毁 VM1"

cpa_req GET "/v1/vms/$VM1_ID"
assert_status 200 "GET /v1/vms/$VM1_ID after delete"
[ "$(json_get data.status)" = "TERMINATED" ] || { echo "[FAIL] 销毁后状态非 TERMINATED: $LAST_BODY" >&2; exit 1; }
[ "$(json_get data.hostPoolStatus)" = "REMOVED" ] || { echo "[FAIL] 强制销毁后 hostPoolStatus 非 REMOVED: $LAST_BODY" >&2; exit 1; }
echo "[OK] VM1 已销毁且 hostPoolStatus=REMOVED"

echo "=== 12. 验证释放的静态 IP 可被新 VM 复用 ==="
cpa_req POST "/v1/vms" "{\"credentialId\":$CRED_ID,\"regionId\":\"local\",\"vpcId\":\"vpc-local\",\"subnetId\":\"subnet-devnet-1\",\"instanceType\":\"$INSTANCE_TYPE\",\"imageId\":\"$IMAGE_ID\",\"count\":1,\"namePrefix\":\"reuse-node-\",\"chargeType\":\"PostPaid\"}"
assert_status 202 "POST /v1/vms (IP reuse)"
REUSE_OP_ID="$(json_get data.id)"
VM3_ID="$(json_get data.vmIds.0)"
wait_op_long "$REUSE_OP_ID" "创建 VM3 验证 IP 复用"

cpa_req GET "/v1/vms/$VM3_ID"
assert_status 200 "GET /v1/vms/$VM3_ID"
VM3_IP="$(json_get data.privateIp)"
[ "$VM3_IP" = "$VM1_IP" ] || { echo "[FAIL] 期望复用 IP $VM1_IP，实际分配 $VM3_IP" >&2; exit 1; }
echo "[OK] 新 VM3($VM3_ID) 成功复用已释放静态 IP: $VM3_IP"

echo "=== 13. 验证 POST /v1/vms/sync 与清理 ==="
cpa_req POST "/v1/vms/sync" "{\"credentialId\":$CRED_ID,\"regionId\":\"local\"}"
assert_status 200 "POST /v1/vms/sync"
echo "[OK] sync 结果: $LAST_BODY"

cpa_req POST "/v1/local/reset"
assert_status 200 "POST /v1/local/reset (post-clean)"
cpa_req GET "/v1/local/status"
assert_status 200 "GET /v1/local/status after reset"
[ "$(json_get data.managedContainers)" = "0" ] || { echo "[FAIL] reset 后仍有残留托管容器: $LAST_BODY" >&2; exit 1; }
echo "[OK] M4.8 local-loop 全特性端到端回归验证全部通过且已清理完毕！"

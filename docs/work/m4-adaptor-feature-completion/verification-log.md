# Verification Log — m4-adaptor-feature-completion (Milestone M4)

**Branch:** `feat/cloud-provider-vm-hosts`  
**Verified Commit:** `1aa066c` (post Agent 2 Round-1 review fixes; zero code changes after verification)  
**JDK:** `JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64` (strictly Java 8 APIs; zero real cloud SDKs in `cloud-provider-adaptor/pom.xml`)

---

## 1. Full Reactor Build & Unit Tests

### Command
```bash
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B clean package
```

### Result
- `cachecloud-parent` — SUCCESS
- `cachecloud-custom` — SUCCESS
- `cachecloud-web` — **43/43** unit tests passed (`0 failures, 0 errors, 0 skipped`), `cachecloud-web.war` built cleanly
- `cloud-provider-adaptor` — **180/180** unit tests passed (`0 failures, 0 errors, 0 skipped`), `cloud-provider-adaptor.jar` built cleanly

### War Placeholder & Resource Integrity Check
```text
unzip -p cachecloud-web/target/cachecloud-web.war WEB-INF/classes/application-local.yml | grep -A 5 'adaptor:'
    adaptor:
      base-url: ${CPA_BASE_URL:http://127.0.0.1:8081}
      access-key: cachecloud-web
      secret-key: ${CPA_CLIENT_CACHECLOUD_WEB_SECRET:}
      connect-timeout-ms: 3000
      read-timeout-ms: 45000

unzip -l cachecloud-web/target/cachecloud-web.war | grep TaskStepMetaDao.xml
     1048  2026-12-02 02:43   WEB-INF/classes/mapper/TaskStepMetaDao.xml
```

---

## 2. Live Verification A — Extended `cloud-provider-adaptor/script/local-loop.sh` (Docker + Mock + Long Polling)

Adaptor launched on `:8081` (`--spring.profiles.active=local --cpa.mock.enabled=true --cpa.operation.poll-interval-ms=2000`) against `cpa-dev-mysql` (`:3307`). Ephemeral HMAC secret & 32-byte AES key generated per run.

```text
=== 1. 检查本地 Docker 环境并清理残留 ===
=== 2. 校验 Swagger /v2/api-docs 端点覆盖 ===
[OK] Swagger /v2/api-docs 覆盖 32 个路径，核心 /v1 端点完整
=== 3. 查找并验证 local-docker 凭证 ===
[OK] local-docker credentialId=1, verify ok=True
=== 4. 若 mock 厂商已启用，验证 4 类凭证认证模式、422/409、模板与重置 ===
[OK] Mock 四类凭证认证、422/409、assume-role-template、reset 与清理全部通过
=== 5. 验证 VPC / 子网同步纳管与 managed=0 删除保护 ===
[OK] VPC/子网同步纳管通过，删除纳管 VPC 被 409 拦截 (vpcRowId=1)
=== 6. 验证规格目录、价格表热加载、运行期 launch-settings 与违规校验 ===
[OK] 规格目录校验通过: total=5, dev-2vcpu-4gb hourlyPrice=0.02
[OK] 运行期 launch-settings 热更新生效且违规机型被 400 拦截
=== 7. 验证 ZonePlan 主从跨区估算与不合规机型拒绝 ===
[OK] ZonePlan estimate 通过: roles=[('devnet-1', 'PRIMARY'), ('devnet-2', 'REPLICA')], projectedMonthlyCost=29.2
=== 8. 批量创建 2 台主从跨区 VM 并验证长轮询 (waitSeconds=30 / 31->400) ===
[OK] 已提交批量创建: opId=42, vmIds=[34, 35]
[OK] 批量创建 2 台 VM 完成(长轮询): opId=42
[OK] 两台 VM 已 RUNNING: VM1=34(10.228.0.11,devnet-1,PRIMARY), VM2=35(10.228.0.12,devnet-2,REPLICA)
=== 9. 验证按 IP 查询与 TCP 22 端口连通 ===
[OK] 两台 VM 的 SSH 22 端口均已连通
=== 10. 验证关机/开机保持静态 IP 与重启即时完成 ===
[OK] 关机 VM1 完成(长轮询): opId=43
[OK] 开机 VM1 完成(长轮询): opId=44
[OK] 关机/开机后静态 IP 保持不变: 10.228.0.11
[OK] 重启操作即时返回 SUCCESS
=== 11. 验证主机池 REGISTERED 保护与强制销毁 ===
[OK] REGISTERED 主机未传 force 被正确拦截 (409 CONFLICT)
[OK] 强制销毁 VM1 完成(长轮询): opId=46
[OK] VM1 已销毁且 hostPoolStatus=REMOVED
=== 12. 验证释放的静态 IP 可被新 VM 复用 ===
[OK] 创建 VM3 验证 IP 复用 完成(长轮询): opId=47
[OK] 新 VM3(36) 成功复用已释放静态 IP: 10.228.0.11
=== 13. 验证 POST /v1/vms/sync 与清理 ===
[OK] sync 结果: {"success":true,"code":"OK","message":null,"data":{"synced":2,"adopted":0,"terminated":0},"requestId":"b706b092-5349-4285-8cb7-8bc2c139dd46"}
[OK] M4.8 local-loop 全特性端到端回归验证全部通过且已清理完毕！
```
Exit code: **0**.

---

## 3. Live Verification B — Integration §12.1 Steps 9 & 10 (Strict `NetworkGuard` + Zone-Labeled Affinity)

Adaptor launched with `--cpa.network.enforce-mode=strict --cpa.network.home.provider-code=docker --cpa.network.home.region-id=local --cpa.network.home.vpc-id=vpc-local`; `cachecloud-web.war` launched on `:8088` with `--cachecloud.cloud.adaptor.home-vpc-id=vpc-local --cachecloud.cloud.adaptor.home-region-id=local`.

```text
[OK] Step 9 strict NetworkGuard (adaptor 409 VPC_MISMATCH + web preview pre-check) passed
[OK] Step 10 planDeploy(1 replica) -> master=10.228.0.11(devnet-1) slave=10.228.0.12(devnet-2)
[OK] Step 10 planDeploy(2 replicas) shortfalls: [{'available': 1, 'message': '可用区 devnet-2 缺少 REPLICA 角色云主机 (需要 2 台, 可用 1 台)', 'missing': 1, 'placementRole': 'REPLICA', 'required': 2, 'zoneId': 'devnet-2'}]
[OK] Post-fix live verification Step 9 & Step 10 ALL PASSED!
```
- Verified `POST /v1/vms` (`vpc-other`) → `409 VPC_MISMATCH` with `{homeVpcId: "vpc-local", targetVpcId: "vpc-other", enforceMode: "strict"}`
- Verified `POST /v1/vpcs` in `strict` mode → `409 VPC_MISMATCH`
- Verified `cachecloud-web` `/manage/cloudVm/preview` refuses `vpc-other` before calling adaptor
- Verified `cachecloud-web` `/manage/cloudVm/launchSettings` POST/GET proxy round-trip
- Verified `CloudVmProvisionTask` with `ZonePlan` (`devnet-1` `PRIMARY` + `devnet-2` `REPLICA`) registers both hosts in `machine_info` (`rack=devnet-1`/`devnet-2`, `extra_desc` `role=PRIMARY`/`REPLICA`) using M4 long polling
- Verified `POST /manage/cloudVm/planDeploy` assigns master (`devnet-1` `PRIMARY`) and slave (`devnet-2` `REPLICA`), and returns actionable `shortfalls[]` on `replicasPerShard=2` without co-locating master and slave
- Verified `CloudVmReleaseTask` completes via M4 batch long polling (`waitFor=all`) and `/v1/local/reset` cleans up completely

Exit code: **0**.

---

## 4. Milestone M4 Exit Checklist (`docs/plans/2026-12-01-milestones.md` §6)
- [x] Every `/v1` endpoint in design §5.3 exists, is exposed in Swagger `/v2/api-docs` (32 paths), and is tested
- [x] `cloud-provider-adaptor/script/local-loop.sh` (extended) green (exit 0)
- [x] Integration §12.1 Step 9 (strict `NetworkGuard`) and Step 10 (zone-labeled affinity + `planDeploy`) pass live (exit 0)
- [x] Zero real cloud SDK dependencies in `cloud-provider-adaptor/pom.xml`
- [x] Independent Agent 2 review signed off (`SPEC: ✅ compliant`, `Ready: Yes`)

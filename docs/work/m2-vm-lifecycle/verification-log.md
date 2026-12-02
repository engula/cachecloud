# Verification log — m2-vm-lifecycle

**Branch:** `feat/cloud-provider-vm-hosts` · **Date:** 2026-12-01 · **JDK:** OpenJDK 11 (`/usr/lib/jvm/java-11-openjdk-amd64`)

## Commands

### 1. Full Reactor Build & Unit Test Suite
```bash
$ JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B package
[INFO] Results:
[INFO] Tests run: 136, Failures: 0, Errors: 0, Skipped: 0
[INFO] Reactor Summary for cachecloud-parent 1.0-SNAPSHOT:
[INFO] cachecloud-parent .................................. SUCCESS
[INFO] cachecloud-custom .................................. SUCCESS
[INFO] cachecloud-web ..................................... SUCCESS
[INFO] cloud-provider-adaptor ............................. SUCCESS
[INFO] BUILD SUCCESS
exit 0
```

### 2. Live Local Docker + MySQL End-to-End Loop (`script/local-loop.sh`)
```bash
$ CPA_AK="cachecloud-web" CPA_SK="<test-hmac-secret>" bash cloud-provider-adaptor/script/local-loop.sh
[OK] adaptor booted and healthy
=== 1. 检查本地 Docker 环境并清理残留 ===
=== 2. 查找 local-docker 凭证 ===
[OK] local-docker credentialId=1
=== 3. 调用 POST /v1/vms/estimate (无副作用) ===
[OK] estimate 校验通过: spec=dev-2vcpu-4gb
=== 4. 批量创建 2 台本地容器云主机 ===
[OK] 已提交批量创建: opId=7, vmIds=[4, 5]
[OK] 批量创建 2 台 VM 完成: opId=7
[OK] 两台 VM 已 RUNNING: VM1=4(10.228.0.11), VM2=5(10.228.0.12)
=== 5. 验证按 IP 查询与 TCP 22 端口连通 ===
[OK] 两台 VM 的 SSH 22 端口均已连通
=== 6. 验证关机/开机保持静态 IP 与重启即时完成 ===
[OK] 关机 VM1 完成: opId=8
[OK] 开机 VM1 完成: opId=9
[OK] 关机/开机后静态 IP 保持不变: 10.228.0.11
[OK] 重启操作即时返回 SUCCESS
=== 7. 验证主机池 REGISTERED 保护与强制销毁 ===
[OK] REGISTERED 主机未传 force 被正确拦截 (409 CONFLICT)
[OK] 强制销毁 VM1 完成: opId=11
[OK] VM1 已销毁且 hostPoolStatus=REMOVED
=== 8. 验证释放的静态 IP 可被新 VM 复用 ===
[OK] 创建 VM3 验证 IP 复用 完成: opId=12
[OK] 新 VM3(6) 成功复用已释放静态 IP: 10.228.0.11
=== 9. 验证 POST /v1/vms/sync 与清理 ===
[OK] sync 结果: {"success":true,"code":"OK","message":null,"data":{"synced":2,"adopted":0,"terminated":0},...}
[OK] local-loop 端到端验证全部通过且已清理完毕！
exit 0
```

## Acceptance scenarios
| AC | Evidence | Result |
|---|---|---|
| AC-1 (FR-1) | `OperationServiceTest` + `OperationControllerTest` pass (incl. concurrency guard, 404/400) | ✅ |
| AC-2 (FR-2) | `OperationPollerTest` + `SshProbeTest` pass (incl. batch live-status check, SSH probe timeout, group isolation, map pruning, throttling) | ✅ |
| AC-3 (FR-3, FR-4, FR-5, FR-6) | `VmServiceTest` + `SshKeyPairServiceTest` + `VmControllerTest` pass (incl. partial-create `result_json`, sync `uk_instance` safety, host-pool 409 guard, dotted IP route, log secret check) | ✅ |
| AC-4 (FR-7) | `script/local-loop.sh` exit 0 against live `cloud-provider-adaptor.jar` + MySQL 8 + Docker containers on `cpa-devnet`; `mvn -B package` green (136/136 tests) | ✅ |

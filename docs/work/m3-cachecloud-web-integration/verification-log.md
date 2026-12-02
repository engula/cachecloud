# Verification Log — m3-cachecloud-web-integration (Milestone M3)

**Date:** 2026-12-02  
**Branch:** `feat/cloud-provider-vm-hosts`  
**Commit:** `33c39f7` (`fix metadata endpoint paths in CloudProviderAdaptorClient`)  
**JDK:** OpenJDK 11 (`/usr/lib/jvm/java-11-openjdk-amd64`)

---

## 1. Full Reactor Build & Scoped Unit Tests (`mvn -B clean package`)

Command:
```bash
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B clean package
```

Output summary:
```text
[INFO] Running com.sohu.cache.web.util.HmacSignerTest
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.021 s - in com.sohu.cache.web.util.HmacSignerTest
[INFO] Running com.sohu.cache.web.controller.CloudVmManageControllerTest
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.665 s - in com.sohu.cache.web.controller.CloudVmManageControllerTest
[INFO] Running com.sohu.cache.web.service.impl.CloudZonePlacementPlannerTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0 s - in com.sohu.cache.web.service.impl.CloudZonePlacementPlannerTest
[INFO] Running com.sohu.cache.web.service.impl.CloudVmServiceImplTest
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.049 s - in com.sohu.cache.web.service.impl.CloudVmServiceImplTest
[INFO] Running com.sohu.cache.web.service.impl.CloudProviderAdaptorClientTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.113 s - in com.sohu.cache.web.service.impl.CloudProviderAdaptorClientTest
[INFO] Running com.sohu.cache.task.tasks.cloud.CloudVmReleaseTaskTest
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.006 s - in com.sohu.cache.task.tasks.cloud.CloudVmReleaseTaskTest
[INFO] Running com.sohu.cache.task.tasks.cloud.CloudVmProvisionTaskTest
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.012 s - in com.sohu.cache.task.tasks.cloud.CloudVmProvisionTaskTest
[INFO] Tests run: 30, Failures: 0, Errors: 0, Skipped: 0
...
[INFO] Tests run: 136, Failures: 0, Errors: 0, Skipped: 0
...
[INFO] Reactor Summary for cachecloud-parent 1.0-SNAPSHOT:
[INFO]
[INFO] cachecloud-parent .................................. SUCCESS [  0.041 s]
[INFO] cachecloud-custom .................................. SUCCESS [  0.682 s]
[INFO] cachecloud-web ..................................... SUCCESS [ 16.742 s]
[INFO] cloud-provider-adaptor ............................. SUCCESS [  3.367 s]
[INFO] ------------------------------------------------------------------------
[INFO] BUILD SUCCESS
```

---

## 2. War Placeholder Survival Check (Integration Design §12.4)

Command:
```bash
unzip -p cachecloud-web/target/cachecloud-web.war WEB-INF/classes/application-local.yml | grep secret-key
```

Output:
```text
      secret-key: ${CPA_CLIENT_CACHECLOUD_WEB_SECRET:}
```

---

## 3. Redis Binary Repository Verification (M3.5)

- Built `cloud-provider-adaptor/docker/repo/redis/redis-6.2.4-make.tar.gz` via `cloud-provider-adaptor/docker/build-redis-pkg.sh` (`BUILD_IMAGE=registry.ap-southeast-1.aliyuncs.com/montplex/ubuntu-build:20.04`, glibc 2.31, compatible with `cpa-dev-vm:ubuntu-22.04`).
- Updated `cachecloud_open.system_resource` (`type=1`) URL to `http://cpa-dev-repo` (without trailing `/redis`).
- Verified `wget http://cpa-dev-repo/redis/redis-6.2.4-make.tar.gz` and `./redis-6.2.4/src/redis-server --version` inside `cpa-dev-vm:ubuntu-22.04` on `cpa-devnet` → `Redis server v=6.2.4`.

---

## 4. End-to-End Local Loop (M3.6 — Integration Design §12.1 Steps 1–8)

Environment:
- `cloud-provider-adaptor.jar` (`local` profile, `:8081` / `:8889`, Docker network `cpa-devnet` `10.228.0.0/24`, `cpa-dev-mysql` `:3307`)
- `cachecloud-web.war` (`local` profile, `:8088` / `:8887`, `cpa-dev-mysql` `:3307`, `cpa-dev-redis` `:6380`, `cpa-dev-repo` nginx on `cpa-devnet`)

Observed output (exit code `0`):
```text
[OK] adaptor up (pid=603926)
[OK] cachecloud-web up (pid=603927)
=== Step 1 & 2: /manage/cloudVm providers, credentials, regions, zones, specs, images ===
providers: {"data":[{"authTypes":["RUNTIME_IDENTITY"],"code":"docker","name":"本地Docker(开发)"}],"status":200,"success":true}
local-docker credentialId=1
[OK] metadata verified: regions/zones/specs(dev-1vcpu-2gb ineligible)/images ok
=== Step 3: POST /manage/cloudVm/provision (count=2) ===
provision response: {"data":{"taskId":22},"status":200,"success":true}
[OK] CloudVmProvisionTask (taskId=22) reached status=4 (expected=4)
  steps: [('init', 4), ('submitProvision', 4), ('waitOperation', 4), ('checkSsh', 4), ('registerMachine', 4), ('showResult', 4)]
=== Step 4: Verify docker containers, SSH banner, machine_room, machine_info & /manage/cloudVm/list ===
cpa-vm-24	Up 3 seconds
cpa-vm-23	Up 4 seconds
[OK] Registered VMs: VM1=23(10.228.0.11), VM2=24(10.228.0.12)
id	name	operator	ip_network
9	docker-devnet-1	??Docker	
id	ip	room	mem	cpu	disk	dis_type	rack	available	extra_desc
17	10.228.0.11	docker-devnet-1	4	2	40	1	devnet-1	1	cloud-provider-adaptor vmId=23 provider=docker region=local zone=devnet-1 role=ANY instanceId=f67a305842ff57222ada8b7890267a9e67d12c3971d358deac4634ebeea95fec
18	10.228.0.12	docker-devnet-1	4	2	40	1	devnet-1	1	cloud-provider-adaptor vmId=24 provider=docker region=local zone=devnet-1 role=ANY instanceId=309bf6290ae41a9fa26f8efcb693c64da8d0c4b061aa3378242a1c7dd91e401c
[OK] SSH banner on 10.228.0.11: SSH-2.0-OpenSSH_8.9p1 Ubuntu-3ubuntu0.18
=== Step 5: Deploy standalone Redis app onto 10.228.0.11 (wget from cpa-dev-repo) ===
[OK] Created app appId=8
addAppDeployTask response: {"message":"应用任务流开始构建，即将跳转任务流部署页面!","taskid":23,"status":"success"}
[OK] RedisStandaloneAppDeployTask (taskId=23) reached status=4 (expected=4)
  steps: [('init', 4), ('checkResourceAllow', 4), ('checkMachineConnect', 4), ('updateMachineAllocateTrue', 4), ('generateInstanceNodes', 4), ('saveInstanceNodes', 4), ('createRedisServerTask', 4), ('waitRedisServerFinish', 4), ('setPasswd', 4), ('updateInstanceStatus', 4), ('deployCollection', 4), ('updateAudit', 4), ('updateMachineAllocateFalse', 4)]
[OK] Standalone Redis instance RUNNING on 10.228.0.11:7480 (status=1 GOOD)
[OK] Redis PING -> PONG
=== Step 6a: Release VM1 while Redis runs -> must ABORT ===
[OK] CloudVmReleaseTask (blocked by running Redis) (taskId=25) reached status=2 (expected=2)
  steps: [('init', 4), ('checkNoInstances', 2), ('unregisterMachine', 0), ('deleteVm', 0), ('waitOperation', 0), ('showResult', 0)]
=== Step 6b: Offline Redis app (/manage/app/offLine.json), then release VM1 -> SUCCESS ===
offline response: {"message":"下线任务已提交，即将跳转任务流页面， taskId:26","taskId":26,"appId":8}
[OK] OffLineAppTask (taskId=26) reached status=4 (expected=4)
  steps: [('init', 4), ('executeOffLineApp', 4), ('updateAppStatus', 4)]
[OK] CloudVmReleaseTask (after offline) (taskId=27) reached status=4 (expected=4)
  steps: [('init', 4), ('checkNoInstances', 4), ('unregisterMachine', 4), ('deleteVm', 4), ('waitOperation', 4), ('showResult', 4)]
ip	available
10.228.0.11	0
id	private_ip	status	host_pool_status
23	10.228.0.11	TERMINATED	REMOVED
[OK] VM1 container gone, machine_info.available=0, cloud_vm.status=TERMINATED
=== Step 7: Stop / Start VM2 -> STOPPED -> RUNNING, keeps IP 10.228.0.12 ===
[OK] After stop: STOPPED 10.228.0.12
[OK] After start: RUNNING 10.228.0.12
=== Step 8: Release VM2 and POST /v1/local/reset ===
[OK] CloudVmReleaseTask (VM2) (taskId=28) reached status=4 (expected=4)
  steps: [('init', 4), ('checkNoInstances', 4), ('unregisterMachine', 4), ('deleteVm', 4), ('waitOperation', 4), ('showResult', 4)]
reset response: {"success":true,"code":"OK","message":null,"data":{"removedContainers":0,"removedIds":[],"terminatedVmRows":0},"requestId":"4d0c7350-598f-4b93-8bf6-8f10c01590c8"}
[OK] Remaining cpa.managed containers: 0
=== ALL M3.6 STEPS 1-8 PASSED ===
```

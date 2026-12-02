# Verification Log — m5-aliyun-provider (Milestone M5)

**Branch:** `feat/cloud-provider-vm-hosts`  
**Verified Commit:** `6f6b313` (post Agent 2 Round-1 review fixes)  
**JDK:** `JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64` (strictly Java 8 APIs & bytecode; Aliyun SDK jars verified major version 51/52)

---

## 1. Dependency Tree & Java 8 Bytecode Verification
```text
com.sohu.tv:cloud-provider-adaptor:jar:1.0-SNAPSHOT
+- com.aliyun:ecs20140526:jar:8.12.0:compile (major version: 51)
|  +- com.aliyun:tea:jar:1.4.1:compile
|  |  \- com.squareup.okhttp3:okhttp:jar:3.14.9:compile
|  +- com.aliyun:tea-openapi:jar:0.3.20:compile
+- com.aliyun:vpc20160428:jar:8.5.1:compile
+- com.aliyun:sts20150401:jar:1.2.0:compile
\- com.aliyun:credentials-java:jar:1.0.8:compile
```
- **Zero `log4j-api`**, **zero `kotlin-stdlib`**, **zero AWS SDK** in M5.

---

## 2. Full Reactor Build & Unit Tests (`mvn -B clean package`)
- `cachecloud-parent` — SUCCESS
- `cachecloud-custom` — SUCCESS
- `cachecloud-web` — **43/43** passing (`0 failures, 0 errors, 0 skipped`)
- `cloud-provider-adaptor` — **197/197** passing (`0 failures, 0 errors, 0 skipped`), including:
  - `AliyunClientFactoryTest` (3/3)
  - `AliyunModelMapperTest` (3/3)
  - `AliyunCloudProviderTest` (7/7)
  - `CloudInitUserDataTest` (3/3)
  - `VmBootstrapServiceTest` (3/3)
  - `AssumeRoleTemplateServiceTest` (3/3)

---

## 3. Live Local Regression (`local-loop.sh` + `/v1/providers`)
- `GET /v1/providers` returned `['aliyun', 'mock', 'docker']`
- Extended `cloud-provider-adaptor/script/local-loop.sh` (13 steps: Swagger, 4 mock auth types, VPC/subnet sync, catalog/prices/launch-settings, ZonePlan estimate & create, long polling, SSH, power cycle, release guard, IP reuse, reset) — **exit 0**

---

## 4. Real-Account Smoke Runbook Note
- No live Alibaba Cloud credentials are present in this sandbox environment; real-account smoke steps (AK/SK + `ram_role_arn` `baseSource=STORED`, fresh ECS SSH with CacheCloud RSA key, stop/start/delete) are documented in `cloud-provider-adaptor/src/main/java/com/sohu/cache/cloud/provider/aliyun/package-readme.md` for operator execution against a test account.

---

## 5. Independent Agent 2 Review
- Round 1 (`5b5dc87..65730cc`): 1 Critical + 5 Important + 4 Minor → all resolved in `6f6b313`.
- Round 2 (`65730cc..6f6b313`): **0 Critical · 0 Important · 0 Minor**, **`SPEC: ✅ compliant`**, **`Ready: Yes`**.

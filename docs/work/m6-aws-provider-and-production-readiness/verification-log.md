# Verification Log — m6-aws-provider-and-production-readiness (Milestone M6)

## 1. Dependency Tree & Java 8 Bytecode Verification (M6.1)
- Added AWS SDK for Java 2.x (`software.amazon.awssdk:bom:2.29.52`, `ec2`, `sts`, `url-connection-client`, excluding `netty-nio-client` and `apache-client`).
- `mvn -pl cloud-provider-adaptor dependency:tree`:
  - Confirmed zero `log4j-api`, zero `io.netty`, zero `apache-client`.
- `javap -v` on `Ec2Client`, `StsClient`, `UrlConnectionHttpClient`:
  - Confirmed bytecode **major version 52 (Java 8)**.

## 2. Full Reactor Build & Unit Tests (Post-Fix `5569faf`)
Command:
```bash
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B clean package
```
Result: **BUILD SUCCESS** (22.5s)
- `cachecloud-custom`: compiled & packaged
- `cachecloud-web`: **43/43** unit tests passed (0 failures, 0 errors, 0 skipped); WAR verified:
  - `WEB-INF/classes/application-online.yml` preserves `${CPA_CLIENT_CACHECLOUD_WEB_SECRET:}`
  - `WEB-INF/classes/mapper/TaskStepMetaDao.xml` non-empty (`1048` bytes)
- `cloud-provider-adaptor`: **210/210** unit tests passed (0 failures, 0 errors, 0 skipped), including:
  - `AwsClientFactoryTest` (all 4 auth types incl. `ASSUME_ROLE` `STORED`/`RUNTIME` & transient `openStsClient` cleanup, region caching & key rotation eviction)
  - `AwsModelMapperTest` (`pending`/`shutting-down` disambiguation, specs/Graviton ARM64, instances/VPC/subnet/image/caller identity, throttling codes)
  - `AwsCloudProviderTest` (all `CloudProvider` operations, `NetworkInterfaces` switch on `assignPublicIp=true`, `Filter("instance-id", ...)` chunking, `InvalidGroup.Duplicate` & `InvalidPermission.Duplicate` idempotent SG handling, SSH key pair import/reuse/versioning, `ProviderException` & `SdkClientException`)
  - `SecretMaskingConverterTest` (JSON, quoted & unquoted KV, SigV4 `Authorization`/`Signature`, env vars, AK prefixes, PEM private keys, and `SecretMaskingThrowableConverter` stack/cause masking)
  - `StartupValidatorOnlineHardeningTest` (`application-online.yml` loopback for app `127.0.0.1` & actuator `127.0.0.1`, `docker=false`, `mock=false`, `network.enforce-mode=strict`, refusal of `mock=true` and IMDS VPC mismatch on `online`)

## 3. Live Hardening, E2E Regression & Penetration-Style Security Verification (M6.6)
1. **Production (`online`) negative startup checks:**
   - `--spring.profiles.active=online --cpa.docker.enabled=true` → exited non-zero (`RC=1`, refused with `cpa.docker.enabled`).
   - `--spring.profiles.active=online --cpa.mock.enabled=true` → exited non-zero (`RC=1`, refused with `cpa.mock.enabled`).
2. **Post-fix live server boot (`5569faf`):**
   - `logback-spring.xml` (`%maskedMsg` + `%maskedEx`) initialized with zero Logback errors/warnings.
   - `GET /v1/providers` returned `['aliyun', 'aws', 'docker', 'mock']`.
3. **Extended `local-loop.sh` (all 13 steps):**
   - Exited `0`: Swagger 32 paths, Mock 4 auth types + 422/409 + template + reset, VPC/subnet sync + `managed=0` guard, catalog + price reload + runtime `launch-settings`, `ZonePlan` estimate, 2-VM cross-zone creation + long-polling + SSH TCP 22, stop/start static IP retention + reboot, `REGISTERED` host-pool guard + force delete + IP reuse + sync & cleanup.
4. **Live penetration-style security checks against running adaptor:**
   - Unsigned `GET /v1/providers` → HTTP `401`
   - Replayed `X-CPA-Nonce` → 1st `200`, 2nd `401`
   - Expired `X-CPA-Timestamp` (`-600s`) → HTTP `401`
   - Tampered request body with original signature → HTTP `401`
   - Create & GET credential (`accessKeySecret` sentinel) → zero plaintext secret in POST/GET responses and zero plaintext credentials or HMAC secret in server logs.

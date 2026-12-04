# AGENTS.md — CacheCloud

Redis management platform (Standalone/Sentinel/Cluster). Java 8, Spring Boot 2.2.9, Maven multi-module. Docs, comments and UI are mostly Chinese — keep it that way.

## Build

- **JDK: use 8 (CI) or 11. JDK 17+ fails** at the `war` goal: `maven-war-plugin:2.2` is not pinned in any pom and cannot access `Properties.defaults` under strong encapsulation. `--add-opens` does not fix it (fails next on `java.text`).
- Locally, default `java` is Temurin 21 (fails). JDK 11 works:
  `JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn clean package`
- Full build from repo root: `mvn -B package` → `cachecloud-web/target/cachecloud-web.war` (also what CI runs, on JDK 1.8, on every push).
- `cachecloud-web` depends on `cachecloud-custom` (`com.sohu.tv.custom:cachecloud-custom:1.0-SNAPSHOT`). Building/selecting `cachecloud-web` alone (`-pl`, `-rf :cachecloud-web`, `mvn spring-boot:run`) fails until you run `mvn install` at the root at least once.

## Tests

- `cachecloud-custom` has no `src/test`, and surefire defaults to `<skipTests>true</skipTests>` in the root pom.
- **`cloud-provider-adaptor`** runs full JUnit 4 + Mockito unit tests (`maven-surefire-plugin` 2.22.2, `<skipTests>false</skipTests>`):
  `JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor test`
- **`cachecloud-web`** runs scoped JUnit 4 + Mockito unit tests strictly for the cloud integration classes (`**/cloud/**/*Test.java`, `**/web/util/HmacSignerTest.java`, `**/Cloud*Test.java`, `surefire-junit47` 2.22.2, `<skipTests>false</skipTests>`):
  `JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cachecloud-web test`
- No linter/formatter config exists.

## Modules and extension points

- `cachecloud-custom` — jar with the pluggable interfaces and their defaults: `LoginComponent`, `EmailComponent`, `WeChatComponent`, `ReportDataComponent`. Default impls are no-ops: they log `Please implement the … logic.` and return `true` (`DefaultReportDataComponent` is empty), so alerts/emails silently "succeed" unless overridden. They are registered in `DefaultCustomConfiguration` via `@ConditionalOnMissingBean`, so deployments override them by defining beans with the same names (`emailComponent`, `weChatComponent`, `loginComponent`, `reportDataComponent`). `spring.main.allow-bean-definition-overriding: true` in `application.yml` is what makes this work. The in-app wiki still says the defaults throw — stale.
- `cachecloud-web` — the app (war, entry `com.sohu.cache.ApplicationStarter`). Both modules share the `com.sohu.cache` package, which is why the `@SpringBootApplication` scan in web picks up custom's beans.
- `cloud-provider-adaptor` — standalone Spring Boot executable jar (`com.sohu.cache.cloud.CloudProviderAdaptorApplication`), ports **8081** (HTTP `/v1/**`, HMAC-SHA256) and **8889** (actuator), own MySQL schema `cloud_provider_adaptor` (`cloud-provider-adaptor/sql/1.0.sql`), MyBatis autoconfigured, **no Maven resource filtering** (Spring `${...}` placeholders survive build).
- `redis-ecs/script/` — host init / redis install shell scripts, copied to target machines by hand (not part of the Maven build).
- Every Java package has a `package-readme.md` beside its sources. Read the one for the package you are about to change before searching broadly: it maps classes to tables, callers, XML wiring and verified dead code / bugs.

## Wiring (mostly XML, not autoconfigured)

- `ApplicationStarter` does `@ImportResource("${spring.application.import}")` → `spring/spring.xml`, which imports the other `spring/spring-*.xml` files (quartz, mybatis, data, mvc, client-report, inspector).
- MyBatis autoconfig is excluded. SQL lives in `resources/mapper/*.xml`, DAO interfaces are scanned from `com.sohu.cache.dao`, type aliases from `com.sohu.cache.entity` and `com.sohu.cache.task.entity` (`spring/spring-mybatis.xml`). Datasource bean `cacheCloudDB` comes from `configuration/DataSourceConfig.java` using `cachecloud.primary.*` properties.
- Static assets are served from `classpath:assets/` and `classpath:static/img/` (`/assets/**`, `/img/**`) — not Spring's default `static/` location. The in-app wiki is markdown under `resources/static/wiki/` rendered with flexmark. Views are Freemarker templates `resources/templates/**/*.html` (`spring.freemarker.suffix: .html`); the 9 `templates/*.ftl` files are email bodies.
- `src/main/resources` is Maven resource-filtered with default delimiters (`${...}`, `@...`): any expression matching a project/system property gets substituted at build time.

## Running locally

- Profiles: `application-{local,test,online,open}.yml`; `local` is the default. All use port 8080 (actuator on 8888).
- Needs MySQL (`cachecloud_open` db, user `cachecloud-open`/`cachecloud-open` from `application-local.yml`) and Redis on `127.0.0.1:6379` (stores task-flow logs). Schema: `cachecloud-web/sql/3.3.sql` is the full current schema and seeds `admin`/`admin`; upgrades are `update X to Y.sql` files in the same dir.
- After a root `mvn install`: `mvn spring-boot:run` inside `cachecloud-web`, or `java -jar cachecloud-web/target/cachecloud-web.war`. Login at `/manage/login`.
- The default `local` profile is deliberately neutered: the current user resolves to `admin` without a cookie (`UserLoginStatusCookieServiceImpl`), and `EnvUtil.isDev` (true for `local*`/`test*`) makes the inspector job and the daily/alert/stat jobs return early — don't expect alerts, instance stats or cleanup to run locally. `app_user.password` is stored in plain text.

## Docs that are stale (trust the poms and yml instead)

`static/wiki/access/init.md` and `quickstart/index.md` mention a `-Ponline` Maven profile, `cachecloud-web-online.war`, port 9999, and `cachecloud-web/script/cachecloud-init.sh` — none of these exist. There are no Maven profiles; the artifact is always `cachecloud-web.war`; port is 8080; scripts are in `redis-ecs/script/`.

## Conventions

- Default branch is `main` (`master` is legacy). Commit messages are short lowercase sentences ("fix ssh bug"), not conventional commits.

## Cloud Provider Adaptor (sub-project in progress)

Any feature or bug fix on `cloud-provider-adaptor` (new module) or on the cachecloud-web integration code starts here:

1. `docs/ai-workflow/README.md`, then `docs/ai-workflow/constitution.md` — required before touching that code (stage model, Agent 1 / Agent 2 roles, TDD rules, hard constraints).
2. `docs/plans/2026-12-01-milestones.md` — what to build next (local dev model first, M0 → M3), each task with design references and its verification.
3. Source of truth, in order: design docs `docs/design/2026-12-01-cloud-provider-adaptor-detailed-design.md` and `docs/design/2026-12-01-cachecloud-cloud-vm-integration-detailed-design.md` → plan `docs/plans/2026-12-01-cloud-provider-adaptor-plan.md` → milestone tasks → `docs/work/<slug>/` task cards → code. Code never silently contradicts the design; change the design first.
4. Features follow `docs/ai-workflow/feature-workflow.md`, bugs `docs/ai-workflow/bugfix-workflow.md`; every stage leaves an artifact under `docs/work/<slug>/`. Tests are TDD (JUnit 4 + Mockito), enabled in `cloud-provider-adaptor` and scoped to the cloud integration classes in `cachecloud-web` (`docs/ai-workflow/tdd-conventions.md`).
5. **Co-located integration (`cachecloud-web` ↔ `cloud-provider-adaptor`)**: both run on the same host (loopback `127.0.0.1:8081`, HMAC-SHA256 via `cachecloud.cloud.adaptor.*` in `application-{local,test,online,open}.yml`). Admin JSON endpoints live under `/manage/cloudVm/*` (`CloudVmManageController`, guarded by `ManageUserLoginInterceptor` in `spring/spring-mvc.xml`); async workflows run via `CloudVmProvisionTask` / `CloudVmReleaseTask` (`task/tasks/cloud/`). Milestones M0–M7 are implemented (including local Docker/Mock providers, `aliyun`, `aws`, and `gcp` real cloud providers, Logback secret masking, `online` profile hardening, and co-located `cloud-provider-adaptor/deploy/systemd/` templates).
6. **Review-driven contracts (2026-12-03)**: `docs/design/2026-12-01-cloud-provider-adaptor-detailed-design.md` §15 lists every contract change from the full-module review — `deleteInstance` now takes `releaseDisks`/`force`; `SecurityGroupSpec.intraCidrs` is a list; `Image`/`RunVmRequest` carry `rootDeviceName`; `VmFilter.action` disambiguates START/DELETE status; the price table is `{"currency","providers"}`; `POST /v1/vms` accepts an optional `idempotencyKey`; `PUT /v1/launch-settings` is a patch (absent field = unchanged); unknown provider code → 404.
7. **End-to-end loops**: `cloud-provider-adaptor/script/local-loop.sh` = adaptor-only (HMAC API); `cachecloud-web/script/cloud-vm-e2e.sh` = web ↔ adaptor (drives `/manage/cloudVm/*`, runs the `task_queue` task via `GET /manage/task/execute?taskId=`, asserts `cloud_vm`/`machine_info`/container/SSH, then releases). Both need the dev stack (`docker compose -f cloud-provider-adaptor/docker/docker-compose.yml up -d`), the dev VM image and a built jar/war. Watch out: `task_step_flow.status` follows `TaskStepFlowEnum` (`SUCCESS=4`), not the stale `sql/3.3.sql` comment.
8. **任务目录**：`docs/design/job-catalog.md` 是 CacheCloud 全部 33 个任务类型（`task/tasks/**`）及其有序步骤的索引；改步骤必须同步该文件，`python3 cachecloud-web/script/e2e_job_catalog.py --suite catalog` 会做一致性校验（静态、秒级）。注意 `task_step_flow.status` 取值是 `READY(0)/RUNNING(1)/ABORT(2)/SUCCESS(4)/SKIP(5)`，`sql/3.3.sql` 里的列注释是旧的。 该脚本另有 `--suite cloud`（云主机开通/释放）和 `--suite redis`（键值分析 + 应用诊断共 16 个任务类，目标是单节点集群模式的 Redis——键值分析会执行 `READONLY`，单机模式会被拒）两个运行时套件。

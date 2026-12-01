# `com.sohu.cache.client`

Module: `cachecloud-web` · Server side of the cachecloud-client SDK integration: topology discovery ("heartbeat") endpoints and ingestion/aggregation of per-minute client statistics reported by applications.

## Purpose
When an application embeds CacheCloud's Java client (`cachecloud-client-redis`), it (1) fetches its Redis topology from this web app and (2) periodically POSTs per-minute command/exception statistics back. This package tree implements both directions plus the scheduled roll-ups that turn the raw rows into the app-level statistics shown in the client-analysis UI.

End-to-end picture of a client report:

1. **Topology fetch** — `GET /cache/client/redis/{cluster|sentinel|standalone}/{appId}.json?clientVersion=…` → `RedisClientController` → `AppClientService.getAppClientInfo` → `AppClientCommand` (Hystrix, 4 s timeout) reads `app_desc` + `instance_info`, returns `{status, shardInfo | sentinels+masterName | standalone, pkey, type}` and upserts the caller's IP/version into `app_client_version_statistic`.
2. **Stats ingest** — `POST /cachecloud/client/v1/reportData/command` or `/v1/reportData/exception` with form fields `clientVersion` and `stats` (JSON = `AppClientReportModel`) → `RedisClientReportDataController` → `JsonUtil.fromJson` → `DealClientReportService.deal` → `AsyncService.submitFuture` on `CLIENT_REPORT_THREAD_POOL` (`"client-report-pool"`, 100 threads, `SynchronousQueue`) as a `KeyCallable` keyed `client-report-pool_<clientIp>` →
   - `AppClientReportCommandService.batchSave` → `app_client_command_minute_statistics` (`command`, `count`, `cost`, `bytesIn/Out`),
   - `AppClientReportExceptionService.batchSave` → `app_client_latency_command` (one row per failed command, `args` truncated to 255 chars) then `app_client_exception_minute_statistics` (`type` 0 = connect failure, 1 = command timeout; `node`, `count`, `cost`, `latency_commands` = comma-separated ids).
   Both also invoke `ReportDataComponent` hooks.
3. **Roll-up** — `AppClientStatisticGatherService` (`bathSave`/`bathAdd`/`bathAddServerCmdCount`, driven from `com.sohu.cache.schedule.jobs`) aggregates those tables into `app_client_statistic_gather`.

## Key classes
| Class | Role |
|---|---|
| `AppClientReportModel` | Lombok `@Data` DTO bound from the `stats` JSON: `appId`, `clientVersion`, `clientIp`, `config` (pool config map, stored as a JSON string), `currentMin`, `cost`, `exceptionModels`, `commandStatsModels`, `otherInfo`. |
| `AppClientReportConstant` | `ClientReportCommandBlacklist = ["info", "ping"]`. Not referenced anywhere. |

Sub-packages: `com.sohu.cache.client.heartbeat` (HTTP controllers), `com.sohu.cache.client.command` (Hystrix topology command + params), `com.sohu.cache.client.service` (service interfaces), `com.sohu.cache.client.service.impl` (implementations).

## How it's wired
Mixed XML and annotations. `spring/spring-client-report.xml` (`default-autowire="byName"`) defines `clientReportExceptionService`, `clientVersionService`, `appInstanceClientRelationService`, `clientReportInstanceService`, `appClientService` — those impls carry no annotation. Annotation-scanned: `@Service` on `AppClientReportCommandServiceImpl`, `@Service("appClientReportExceptionService")`, `@Service("appClientStatisticGatherService")`. `dealClientReportService` is created by `@Bean(initMethod = "init")` in `com.sohu.cache.configuration.AppClientReportBean`. Controllers are `@RestController`/`@Controller`. DAOs are MyBatis mappers from `classpath:mapper/*.xml` scanned under `com.sohu.cache.dao`.

## Dependencies
- Uses: `com.sohu.cache.dao` (`AppDao`, `InstanceDao`, `AppClientVersionDao`, `AppClientCommandStatisticsDao`, `AppClientExceptionStatisticsDao`, `AppClientLatencyCommandDao`, `AppClientStatisticGatherDao`, `AppStatsDao`, `InstanceSlowLogDao`, `InstanceLatencyHistoryDao`), `com.sohu.cache.async`, `com.sohu.cache.report.ReportDataComponent`, `com.sohu.cache.stats.app.AppStatsCenter`, `com.sohu.cache.task.tasks.daily.TopologyExamTask`, `com.sohu.cache.util` (`JsonUtil`, `MapUtil`, `ObjectConvert`, `ConstUtils`), Hystrix, fastjson, Lombok.
- Used by: the SDK over HTTP; `com.sohu.cache.web.controller.AppClientDataShowController` and `ClientManageController` (read side); `com.sohu.cache.schedule.jobs.GatherAppClientStatisticsJob`, `GatherAppClientStatisticsServerCmdCountJob`, `ReviseAppClientStatisGatherJob`.

## Notes
- Legacy protocol still present: `POST /cachecloud/client/reportData.json` is an empty handler; `RedisClientOldController` serves `/cache/client/redis/{type}/old/{appId}.json` through `Model` + `ContentNegotiatingViewResolver`; `clientReportExceptionService` reads the old `app_client_exception_minute_stat` table.
- `appInstanceClientRelationService` and `clientReportInstanceService` are wired but have no callers outside this tree (`AppInstanceClientRelationService.batchSave` is never invoked).
- Ingest is fire-and-forget: `deal()` returns `true` as soon as the task is submitted, so the HTTP response is 201 even if the DB write fails later or the pool rejects the task (`SynchronousQueue`; `AsyncService.submitFuture` only logs).
- `clientIpFilter` is a stub (drops only blank IPs; a `todo` marks it as the extension point for custom filtering).
- `pkey` (the app's password key) is included in the topology response when the reported `clientVersion` parses to ≥ 1.7.

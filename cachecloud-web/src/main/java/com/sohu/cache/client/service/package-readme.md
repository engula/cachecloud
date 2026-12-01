# `com.sohu.cache.client.service`

Module: `cachecloud-web` · Service interfaces for the client subsystem: topology lookup, report ingestion, client-version tracking, exception statistics and scheduled roll-ups.

## Purpose
Contracts between the controllers in `com.sohu.cache.client.heartbeat` / `com.sohu.cache.client.command`, the read-side UI controllers (`AppClientDataShowController`, `ClientManageController`), the Quartz gather jobs and the implementations in `com.sohu.cache.client.service.impl`. Two generations coexist: the v1 "statistics" services (`AppClientReport*`) backed by the `*_minute_statistics` tables, and the older "stat" services (`ClientReportExceptionService`, `AppInstanceClientRelationService`) backed by `app_client_exception_minute_stat` / `app_client_instance`.

## Key classes
| Class | Role |
|---|---|
| `AppClientService` | `getAppClientInfo(AppClientParams)` → topology map for an app (cluster/sentinel/standalone). |
| `DealClientReportService` | `init()` registers the client-report thread pool; `deal(AppClientReportModel)` enqueues asynchronous persistence of one report. |
| `AppClientReportCommandService` | `batchSave(...)` per-minute command rows; UI queries `getAppDistinctCommand`, `getAppDistinctClients`, `getAppCommandClientStatistics`, `getAppClientStatisticsByCommand`, `getSumCmdStatByCmd`/`getSumCmdStatByClient`. |
| `AppClientReportExceptionService` | `batchSave(...)` per-minute exception rows (+ failed-command details); `getAppExceptionStatisticsMap`, `getDistinctClientNodeStatistics`, `getAppDistinctClientConfig`, `getAppClientConfigs`, `getLatencyCommandDetail(s)…`, `getSumCmdExpStatGroupByNode`. |
| `AppClientStatisticGatherService` | Scheduled roll-ups: `bathSave`, `bathAdd`, `bathAddServerCmdCount` (method names really are spelled "bath"). |
| `ClientVersionService` | `saveOrUpdateClientVersion`, `getAppAllClientVersion`, `getAppMaxClientVersion`, `getAllMaxClientVersion`, `getAll`. |
| `ClientReportExceptionService` | Legacy: `getAppExceptionList`/`getAppExceptionCount` (paged, by exception type and client IP), `getInstanceExceptionStat(ip, collectTime)`. |
| `AppInstanceClientRelationService` | Legacy: `batchSave(List<AppClientCostTimeStat>)`, `getAppInstanceClientRelationList(appId, date)` — no production callers. |
| `ClientReportInstanceService` | Legacy: `getInstanceInfoByHostPort(host, port)` with a `host:port → InstanceInfo` cache — no production callers. |

## How it's wired
Five of the nine are declared as XML beans in `spring/spring-client-report.xml` (`clientReportExceptionService`, `clientVersionService`, `appInstanceClientRelationService`, `clientReportInstanceService`, `appClientService`; the file has `default-autowire="byName"`, so impl setters are populated by property name). `AppClientReportCommandService`, `AppClientReportExceptionService` and `AppClientStatisticGatherService` are backed by annotation-scanned `@Service` impls. `DealClientReportService` is a `@Bean(initMethod = "init")` in `com.sohu.cache.configuration.AppClientReportBean`. Consumers inject either by type (`@Autowired`) or by bean name (`@Resource(name = "clientReportExceptionService")`, `applicationContext.getBean("appClientStatisticGatherService")`).

## Dependencies
- Uses: `com.sohu.cache.client.AppClientReportModel`, `com.sohu.cache.client.command.AppClientParams`, `com.sohu.cache.entity` (`AppClientVersion`, `AppClientExceptionStat`, `ClientInstanceException`, `AppClientCostTimeStat`, `AppInstanceClientRelation`, `InstanceInfo`), `com.sohu.cache.web.util.Page`.
- Used by: `com.sohu.cache.client.heartbeat`, `com.sohu.cache.client.command.AppClientCommand`, `com.sohu.cache.web.controller.AppClientDataShowController`, `com.sohu.cache.web.controller.ClientManageController`, `com.sohu.cache.schedule.jobs` (`GatherAppClientStatisticsJob`, `GatherAppClientStatisticsServerCmdCountJob`, `ReviseAppClientStatisGatherJob`).

## Notes
- `AppClientReportConstant.ClientReportCommandBlacklist` (parent package) is never applied — `info`/`ping` are not filtered anywhere in the ingest path.
- `AppClientStatisticGatherService.bathSave` is the "save" variant (uses the DAOs' `batchSave*` methods) and `bathAdd` the incremental one (`batchAdd*`); see `com.sohu.cache.client.service.impl` for the exact per-table behaviour.

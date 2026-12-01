# `com.sohu.cache.client.service.impl`

Module: `cachecloud-web` · Implementations of the `com.sohu.cache.client.service` interfaces.

## Purpose
Concrete services that turn `AppClientReportModel` into rows in the `app_client_*` tables, serve the read-side queries used by the client-analysis pages, keep the client-version table up to date and run the scheduled roll-ups. Nearly every method catches and logs exceptions (returning `false`/empty), so a bad report never propagates to the HTTP thread.

## Key classes
| Class | Role |
|---|---|
| `DealClientReportServiceImpl` | `init()` → `asyncService.assemblePool(CLIENT_REPORT_POOL, CLIENT_REPORT_THREAD_POOL)`; `deal()` submits a `KeyCallable` (key `client-report-pool_<clientIp>`) that calls `AppClientReportCommandService.batchSave` and `AppClientReportExceptionService.batchSave`. |
| `AppClientReportCommandServiceImpl` | `@Service`. Maps each `commandStatsModels` entry to `AppClientCommandStatistics` via `MapUtil.mapToObject`, sets `appId`/`clientIp`/`currentMin`, `AppClientCommandStatisticsDao.batchSave` → `app_client_command_minute_statistics`, then `reportDataComponent.reportCommandData`. Read methods delegate to the same DAO. |
| `AppClientReportExceptionServiceImpl` | `@Service("appClientReportExceptionService")`. Maps `exceptionModels` → `AppClientExceptionStatistics`; nested `commandFailedModels` → `AppClientLatencyCommand` rows (`app_client_latency_command`, generated ids joined into `latency_commands`, `args` truncated to 255); `AppClientExceptionStatisticsDao.batchSave` → `app_client_exception_minute_statistics`, then `reportDataComponent.reportExceptionData`. Read methods join the two tables by node. |
| `AppClientStatisticGatherServiceImpl` | `@Service("appClientStatisticGatherService")`. Roll-ups into `app_client_statistic_gather`: connection/command exceptions, command stats, slow-log and latency counts, app stats, connected clients, topology exam, server-side command counts. |
| `AppClientServiceImpl` | `<bean id="appClientService">` (XML). Owns the `appClientMap` fallback cache; `@PostConstruct initApps()` pre-warms it for all online apps; `getAppClientInfo` executes a new `AppClientCommand`. |
| `ClientVersionServiceImpl` | `<bean id="clientVersionService">` (XML). `AppClientVersionDao` upsert into `app_client_version_statistic` (`on duplicate key`). |
| `ClientReportExceptionServiceImpl` | `<bean id="clientReportExceptionService">` (XML). Legacy reads on `app_client_exception_minute_stat`. |
| `AppInstanceClientRelationServiceImpl` | `<bean id="appInstanceClientRelationService">` (XML). Converts `AppClientCostTimeStat` → `AppInstanceClientRelation` → `app_client_instance`. Unused. |
| `ClientReportInstanceServiceImpl` | `<bean id="clientReportInstanceService">` (XML). Static `ConcurrentHashMap` cache of `host:port → InstanceInfo` backed by `InstanceDao.getInstByIpAndPort`. Unused. |

## How it's wired
Mixed XML/annotation, mirroring the interfaces (see `com.sohu.cache.client.service`): XML beans rely on `default-autowire="byName"` and setter injection (`setAppClientVersionDao`, `setInstanceDao`, `setAppInstanceClientRelationDao`, …), except `AppClientServiceImpl` which is an XML bean with `@Autowired` fields and a `@PostConstruct` method. `@Service` impls use `@Autowired`/`@Resource` fields. `DealClientReportServiceImpl` has no annotation of its own; it is instantiated by `com.sohu.cache.configuration.AppClientReportBean` with `initMethod = "init"`.

## Dependencies
- Uses: `com.sohu.cache.dao` (`AppClientCommandStatisticsDao`, `AppClientExceptionStatisticsDao`, `AppClientLatencyCommandDao`, `AppClientExceptionStatDao`, `AppClientVersionDao`, `AppClientStatisticGatherDao`, `AppInstanceClientRelationDao`, `AppStatsDao`, `InstanceSlowLogDao`, `InstanceLatencyHistoryDao`, `AppDao`, `InstanceDao`), `com.sohu.cache.async`, `com.sohu.cache.report.ReportDataComponent`, `com.sohu.cache.stats.app.AppStatsCenter`, `com.sohu.cache.task.tasks.daily.TopologyExamTask`, `com.sohu.cache.util.MapUtil`, `com.sohu.cache.web.util.DateUtil`, fastjson (`JSON.toJSONString(config)`), Lombok `@Slf4j`, Hystrix (via `AppClientCommand`).
- Used by: controllers and jobs listed in `com.sohu.cache.client`.

## Notes
- Tables written: `app_client_command_minute_statistics`, `app_client_exception_minute_statistics`, `app_client_latency_command`, `app_client_version_statistic`, `app_client_statistic_gather` (and legacy `app_client_instance`).
- `AppClientReportCommandServiceImpl.batchSave` calls `generate(...)` twice per model (once in `filter`, once in `map`) — double work, otherwise harmless.
- `AppClientReportExceptionServiceImpl.generate` saves the latency-command rows *before* the parent statistic row and relies on `useGeneratedKeys` (`AppClientLatencyCommandDao.xml`) to back-fill their ids into `latency_commands`.
- `AppClientStatisticGatherServiceImpl.bathSave` uses the `batchSave*` DAO methods and additionally stores connected-client counts (`appStatsCenter.getOnlineAppConnClients`) and topology exam results (`topologyExamTask.checkAppsTopology(null)`); `bathAdd` uses the `batchAdd*` methods but still `batchSaveAppStats`. `bathAddServerCmdCount` derives `serverCmdCount` from hourly `AppStats` (`AppStatsDao.getAppHourStatsByTime`), with `gatherTime` formatted `yyyy-MM-dd`.
- `ClientReportExceptionServiceImpl` (XML) receives `clientReportInstanceService` and `appClientVersionDao` through setters it never uses.

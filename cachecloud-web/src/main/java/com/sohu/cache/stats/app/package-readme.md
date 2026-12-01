# `com.sohu.cache.stats.app`

Module: `cachecloud-web` · Application-level statistics and application lifecycle operations.

## Purpose
Interfaces for everything that operates at the application (appId) level: querying/aggregating app statistics (minute, hour, daily), generating app daily emails, creating/deploying/offline/scaling apps, importing externally-managed Redis instances, running data-migration tools, and checking persistence configuration. Despite the package name, only `AppStatsCenter` and `AppDailyDataCenter` are "statistics"; the rest are operational services. Controllers in `com.sohu.cache.web.controller` and Quartz jobs in `com.sohu.cache.schedule.jobs` call these; the heavy lifting is delegated to `com.sohu.cache.redis` and `com.sohu.cache.machine`.

## Key classes
| Class | Role |
|---|---|
| `AppStatsCenter` | App-level read model: `AppDetailVO` (memory/hit/disk/fragmentation aggregates over an app's instances), minute/hour command and stats series, top-N commands, peak command count, slow-log and latency lookups, app topology summary, platform totals (`getAppTotalStat`, cached in JVM for 2 minutes). |
| `AppDailyDataCenter` | Builds and emails the per-app daily report, persists it to `app_daily`, and reads a stored day back (`getAppDailyData`). |
| `AppDeployCenter` | App lifecycle: create app, allocate/deploy resources (standalone/sentinel/cluster), offline, modify app config, vertical expansion (maxmemory), horizontal scaling (add cluster nodes, slot migration with reshard progress), clean app data. |
| `ImportAppCenter` | Register an already-running external Redis deployment: validate `ip:port[:memOrMasterName]` lines against liveness/password/sentinel master name, then insert app and instances. |
| `RedisMigrateToolCenter` | Data migration using the open-source `redis-migrate-tool`: validate config, generate and upload `rmt-<ts>.conf`, start the tool, stop by pid. |
| `RedisShakeCenter` | Data migration using `redis-shake`: same shape as `RedisMigrateToolCenter` plus `showProcess` and `checkData` (builds a `redis-full-check` command). |
| `AppDataMigrateCenter` | Read-side helpers for migration tasks: list/search tasks, tail tool log/config/compare log over SSH, live `INFO` of the migrate tool; infers and persists task status from log keywords. |
| `AppPersistenceCheckCenter` | One method, `checkAndFixAppPersistence()`: for every published app with a non-default persistence type, verify (and fix) its persistence config and email admins on failure. |

## How it's wired
No beans are defined here. Each interface has exactly one implementation in `com.sohu.cache.stats.app.impl`, registered via `@Service` (most with an explicit bean name equal to the lower-camel interface name; `AppDataMigrateCenterImpl` and `RedisShakeCenterImpl` use the default `@Service` name). Callers either inject by type or look the bean up by name (`AppDailyJob` -> `appDailyDataCenter`, `AppPersistenceCheckJob` -> `appPersistenceCheckCenter`).

## Dependencies
- Implementations: `com.sohu.cache.stats.app.impl`
- Used by: `com.sohu.cache.web.controller` (`AppController`, `AppManageController`, `AppAutomationApiController`, `BaseController`, `ImportAppController`, `AppDataMigrateController`, `InstanceController`, `TotalManageController`, `AppClientDataShowController`); `com.sohu.cache.schedule.jobs` (`AppDailyJob`, `AppPersistenceCheckJob`); also `com.sohu.cache.web.service.impl` (`AppServiceImpl`, `AppAutoCapacityServiceImpl`), `com.sohu.cache.web.util.AppEmailUtil`, `com.sohu.cache.task` (`BaseTask`, `AppWechatUtil`, `TopologyExamTask`), `com.sohu.cache.inspect.impl`, `com.sohu.cache.client.service.impl.AppClientStatisticGatherServiceImpl` — all of which consume `AppStatsCenter` and/or `AppDailyDataCenter`.

## Notes
- Time formats expected by `AppStatsCenter`: minute/hour series use `yyyyMMddHHmm`; `getAppHitRatioList` uses `yyyyMMdd`. The `V2` methods accept a `TimeDimensionalityEnum` (`MINUTE`/`HOUR`) and return an empty list for anything else.
- `AppDeployCenter.getHorizontalProcess` is declared but has no callers outside the package.
- `RedisMigrateToolCenter.sampleCheckData` is declared but its implementation is entirely commented out (returns `null`).

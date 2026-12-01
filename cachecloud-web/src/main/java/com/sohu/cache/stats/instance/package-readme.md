# `com.sohu.cache.stats.instance`

Module: `cachecloud-web` · Instance-level statistics, alerting and lifecycle operations.

## Purpose
Interfaces for everything that operates on a single Redis instance (or on all instances at once): reading per-minute/per-instance statistics out of MySQL and live Redis, evaluating alert thresholds against the last minute of collected stats and emailing alerts, and start/stop/forget/log/config operations on existing instances (including the pod-rescheduled recovery flow). Controllers in `com.sohu.cache.web.controller`, the Quartz job `InstanceAlertValueJob`, and several services in `com.sohu.cache.redis`, `com.sohu.cache.machine`, `com.sohu.cache.task` and `com.sohu.cache.web.service` call these.

## Key classes
| Class | Role |
|---|---|
| `InstanceStatsCenter` | Instance read/write model. Reads: `InstanceInfo` by id, `InstanceStats` by id / all / by ip (with a live `isRun` + `INFO` check), per-instance command series and per-app `Table<instanceId, hostPort, Map<command, List<InstanceMinuteStats>>>` from the per-minute "standard stats" diff maps, plus `executeCommand` on an instance. Writes: `saveStandardStats` (upsert of `INFO` + `CLUSTER INFO` snapshot and its per-minute diff). |
| `InstanceAlertConfigService` | CRUD over alert threshold rows (`instance_alert_configs`) by type (`ALL_ALERT`/`INSTANCE_ALERT`/`APP_ALERT`), plus `monitorLastMinuteAllInstanceInfo()`: evaluates every configured threshold against the previous minute's stats for every online instance and sends admin/app alert emails. |
| `InstanceDeployCenter` | Lifecycle operations on existing instances: `startExistInstance` (with/without Redis resource check), `shutdownExistInstance`, cluster `forget` of one node or of all `fail` nodes, tail of the instance log, `CONFIG SET` with audit update, pod host-change detection (`podChangeStatus`) and recovery of stopped instances after a pod restart (`checkAndStartExceptionInstance`). |

## How it's wired
No beans here. The three implementations live in `com.sohu.cache.stats.instance.impl` and are annotation-scanned `@Service` beans named `instanceStatsCenter`, `instanceAlertConfigService` and `instanceDeployCenter`. `InstanceAlertValueJob` looks `instanceAlertConfigService` up by bean name; everything else injects by type.

## Dependencies
- Implementations: `com.sohu.cache.stats.instance.impl`
- Used by: `com.sohu.cache.web.controller` (`InstanceController`, `InstanceManageController`, `AppController`, `AppClientDataShowController`, `InstanceAlertValueController`, `BaseController`, `OperationController`); `com.sohu.cache.schedule.jobs.InstanceAlertValueJob`; `com.sohu.cache.redis.impl` (`RedisCenterImpl`, `RedisDeployCenterImpl`, `RedisConfigTemplateServiceImpl`); `com.sohu.cache.machine.impl.MachineCenterImpl`; `com.sohu.cache.task.BaseTask`; `com.sohu.cache.web.service.impl` (`AppScrollRestartServiceImpl`, `MigrateServiceImpl`); `com.sohu.cache.interceptor.AppAndInstanceAuthorityInterceptor`; `com.sohu.cache.inspect.impl` (`AppMemInspector`, `AppClientConnInspector`).

## Notes
- `InstanceStatsCenter.saveStandardStats` is the write path for Redis instance monitoring: it is called from `RedisCenterImpl` (per instance) and `MachineCenterImpl` (machine stats), so this package is both a consumer and a producer of the statistics tables it reads.
- `getCommandStatsList` reads the `cmdstat_<name>` key; `getStandardStatsList`/`getInstanceMinuteStatsList` read the metric named by each entry of `commands` (e.g. CPU and network metrics). All of them take values straight from the per-minute `diff` JSON stored in `instance_minute_stats` with no aggregation.

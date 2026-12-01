# `com.sohu.cache.schedule`

Module: `cachecloud-web` · Root of the scheduling tree: Quartz wiring for the platform's periodic jobs plus the trigger-management services behind the admin "quartz" page.

## Purpose
Holds the two interfaces through which the web layer lists, pauses, resumes and removes Quartz triggers (`SchedulerCenter`, `TriggerCenter`), and is the parent of the packages that actually run things: `com.sohu.cache.schedule.jobs` (the Quartz `Job` classes), `com.sohu.cache.schedule.brevity` (the per-instance / per-machine "short-frequency" collection dispatcher) and `com.sohu.cache.schedule.impl` (the two implementations). Read this README for *where* jobs and cron expressions are defined and *which scheduler* runs them; the per-job catalogue is in `com.sohu.cache.schedule.jobs`.

## Key classes
| Class | Role |
|---|---|
| `SchedulerCenter` | Interface: `getTrigger`, `unscheduleJob`, `pauseTrigger`, `resumeTrigger` on the clustered scheduler; `getAllTriggers` / `getTriggersByNameOrGroup` list triggers from the `QRTZ_` tables. |
| `TriggerCenter` | Same pause/resume/remove plus `getTriggersByJobGroup` and `searchTriggerByNameOrGroup`. Implemented by `com.sohu.cache.schedule.impl.TriggerCenterImpl` but injected nowhere. |

## How it's wired
Entirely XML: `cachecloud-web/src/main/resources/spring/spring-quartz.xml`, the first import of `spring/spring.xml`, which `com.sohu.cache.ApplicationStarter` pulls in via `@ImportResource("${spring.application.import}")`. There is no annotation-based scheduling (no `@Scheduled`, no `@DisallowConcurrentExecution`) and no code calls `Scheduler.scheduleJob`, `JobBuilder` or `TriggerBuilder` — every Quartz job and trigger is a static bean, and every cron is a literal `cronExpression` property in that XML.

Two `SchedulerFactoryBean`s (both `autoStartup=true`, `startupDelay=10` s, `overwriteExistingJobs=true`, `applicationContextSchedulerContextKey=applicationContext`):

| Bean | Job store | Registered triggers | Thread pool |
|---|---|---|---|
| `clusterScheduler` | JDBC on `cacheCloudDB`: `LocalDataSourceJobStore`, `tablePrefix=QRTZ_`, `isClustered=true`, check-in 15 s, `misfireThreshold=60000` ms, `instanceName=CacheCloudScheduler`, `instanceId=AUTO` | 16 triggers / 15 job details (the inspector job has two triggers) | `quartzThreadPool`: `ThreadPoolTaskExecutor` 200/200 threads, queue 1024, `DiscardPolicy` |
| `jvmQuartzScheduler` | `RAMJobStore`, `instanceName=cachecloudJvmScheduler`; not clustered, so every app node runs its own copy | 2 triggers: `systemConfigRefreshTrigger`, `dispatcherBrevityScheduleTrigger` | `jvmQuartzThreadPool`: 30/30 threads, queue 200, `DiscardPolicy` |

Jobs are `JobDetailFactoryBean`s (`durability=true`; only `taskExecuteJobDetail` sets `requestsRecovery=true`) paired with `CronTriggerFactoryBean`s. Job classes reach Spring beans through `context.getScheduler().getContext().get("applicationContext")` (`CacheBaseJob.APPLICATION_CONTEXT_KEY` in `com.sohu.cache.schedule.jobs`). The scheduler bean is obtained by name: `@Autowired Scheduler clusterScheduler` in `com.sohu.cache.schedule.impl`, `@Qualifier("clusterScheduler")` in `com.sohu.cache.web.controller.TriggerController`.

## Dependencies
- Uses: Quartz 2.2.1 via Spring's `SchedulerFactoryBean`; `cacheCloudDB` (`com.sohu.cache.configuration.DataSourceConfig`) as the clustered job store; `com.sohu.cache.dao.QuartzDao` over `QRTZ_TRIGGERS` / `QRTZ_CRON_TRIGGERS` for listings; `com.sohu.cache.entity.TriggerInfo`.
- Used by: `com.sohu.cache.web.controller.QuartzManageController` (`/manage/quartz/list|pause|resume|remove`, via `SchedulerCenter`), `TriggerController` (scheduler bean directly), and every job class in the sub-packages.

## Notes
- Static vs. dynamic: Quartz knows only the 18 XML triggers. Per-instance / per-machine collection is *not* done with Quartz triggers — `com.sohu.cache.schedule.brevity` keeps a task registry outside Quartz and fans work out on an in-process thread pool. The per-row cron builders in `com.sohu.cache.util.ScheduleUtil` (`getMinuteCronByAppId`, `getMachineStatsCron`, `getFiveMinuteCronByHostId`, `getRedisSlowLogCron`, `getHourCronByHostId`) have no callers; consequently the `system_config` key `cachecloud.machine.stats.cron.minute` (`ConstUtils.MACHINE_STATS_CRON_MINUTE`) drives nothing — its only use is the "请等待N分钟" hint in `AppStatController` / `MachineManageController`.
- `overwriteExistingJobs=true`: XML definitions are re-registered on every boot, so a trigger removed through `/manage/quartz/remove` is back after a restart.
- The admin page reads `QRTZ_TRIGGERS`, i.e. only `clusterScheduler`; the two `jvmQuartzScheduler` triggers (RAM store) never appear there and cannot be paused from the UI. `TotalManageController` also counts trigger states / misfires through `QuartzDao`.
- XML comment vs. value: `appInspectorTrigger` is commented "20分钟执行一次" but its cron is `0 0/10 * ? * *`; both thread-pool comments describe running the rejected task on the caller thread, but the configured handler is `ThreadPoolExecutor$DiscardPolicy` (a full queue silently drops the run). `misfireInstruction=2` (`MISFIRE_INSTRUCTION_FIRE_ONCE_NOW`) is set on `systemConfigRefreshTrigger`, `hostInspectorTrigger`, `appInspectorTrigger` and `instanceAlertValueTrigger`; all other triggers use the smart policy.
- `TriggerController` (`/cache/triggers/pause|resume/{appId}/{type}/{host}/{port}`) builds `TriggerKey(ip:port, "")`; no trigger with that key exists in the XML, so these endpoints do nothing.
- Schema: `cachecloud-web/sql/3.3.sql` creates the 11 `QRTZ_*` tables in upper case, matching `tablePrefix`; the 2.0 / 3.0 dumps use lower-case `qrtz_*`.
- `logback-spring.xml` routes `org.quartz` (and `QuartzSchedulerThread` at DEBUG) to a separate `quartz.log`.

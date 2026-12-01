# `com.sohu.cache.schedule.brevity`

Module: `cachecloud-web` · "短频" (short-frequency) task scheduling: the contract and the two Quartz entry points that drive per-instance / per-machine collection.

## Purpose
Quartz is not used to schedule one trigger per Redis instance or per machine. Instead, two fixed Quartz jobs call the single `BrevityScheduler` bean: one keeps the set of resources to poll in sync with the database, the other decides every minute which of those resources are due and hands them to collection services. This package has the interface, the two job classes and the enum of task types; the logic lives in `com.sohu.cache.schedule.brevity.impl`.

## Key classes
| Class | Role |
|---|---|
| `BrevityScheduler` | Interface: `maintainTasks()` (sync the resource registry) and `dispatcherTasks()` (run due tasks). |
| `BrevitySchedulerJob` | Quartz job (extends `CacheBaseJob`) that calls `BrevityScheduler.maintainTasks()`. |
| `DispatcherBrevityScheduleJob` | Quartz job (extends `CacheBaseJob`) that calls `BrevityScheduler.dispatcherTasks()`. |
| `BrevityScheduleType` | Enum of task types with id, period and label: `REDIS_INFO(10, 1 min, "redis基本信息采集")`, `REDIS_SLOWLOG(11, 20, "redis慢查询采集")`, `REDIS_LATENCY(12, 1, "redis延迟事件信息采集")`, `MACHINE_INFO(50, 1, "机器信息采集")`, `MACHINE_MONITOR(51, 20, "机器监控报警任务")`, `MACHINE_NMON(52, 5, "机器nmon数据采集")`. `typeOf(int)` is the reverse lookup. |

Sub-package: `com.sohu.cache.schedule.brevity.impl` (the two implementations).

## How it's wired
Both jobs are plain `Job` classes instantiated by Quartz (no `@Component`); they look up the `BrevityScheduler` bean from the `ApplicationContext` placed in the scheduler context (`applicationContextSchedulerContextKey`). Triggers are in `spring/spring-quartz.xml`:

| Job detail (name / group) | Trigger bean | Cron | Scheduler |
|---|---|---|---|
| `dispatcherBrevityScheduleJobDetail` / `dispatcherBrevityScheduleGroup` | `dispatcherBrevityScheduleTrigger` | `1 0/1 * ? * *` (second 1 of every minute) | `jvmQuartzScheduler` (RAM store) |
| `maintainBrevitySchedulerJob` / `maintainBrevitySchedulerGroup` | `maintainBrevitySchedulerTrigger` | `30 0/1 * ? * *` (second 30 of every minute) | `clusterScheduler` (JDBC, clustered) |

## Dependencies
- Uses: `com.sohu.cache.schedule.jobs.CacheBaseJob`; `com.sohu.cache.entity.BrevityScheduleTask` (built by the implementations).
- Used by: `spring/spring-quartz.xml` (both job classes); `com.sohu.cache.schedule.brevity.impl` implements the interface.

## Notes
- The two entry points deliberately run on different schedulers: the registry sync is clustered (once per minute for the whole cluster), while the dispatch runs in every JVM; the nodes then compete for each task through the claim mechanism of the implementation (Redis `SET NX` or an optimistic SQL update, see the impl README).
- Both jobs are `durability=true`; the dispatcher is the only CacheCloud job besides `SystemConfigRefreshJob` that is *not* visible in the `QRTZ_` tables and the `/manage/quartz/list` page.
- `BrevityScheduleType` is also referenced from `com.sohu.cache.entity.BrevityScheduleTask.getBrevityScheduleType()` (derived from `type`, not serialized).

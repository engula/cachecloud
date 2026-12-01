# `com.sohu.cache.task.tasks.daily`

Module: `cachecloud-web` · Examination tasks over machine capacity and application topology.

## Purpose
Two read-only examination tasks that collect findings about machine usage and about master/slave/sentinel placement across physical hosts. `TopologyExamTask` is also used as a plain bean by code outside the task flow. Touch this package to change the exam rules; the thresholds and finding texts live in `com.sohu.cache.task.constant`.

## Key classes
| Class | Role |
|---|---|
| `MachineExamTask` | Steps `init` → `prepareAppParam` → `executeMachineExam` → `showMachineExamResult` (no-op). Params `machineIpList`, `useType`. Loads `MachineStats` per IP, computes used-memory, applied-memory and used-CPU (instance count / CPU) ratios and collects hosts over the `MachineExamContants` thresholds into an in-memory `examResult` list that is never persisted or sent. Enqueued by `ExamToolController` via `addMachineExamTask`. |
| `TopologyExamTask` | Steps `init` → `prepareAppParam` → `executeAppTopologyExam` → `showAppTopologyExamResult`. Params `examType` (`ExamToolEnum.EXAM_ALL` 0, `EXAM_NON_TEST` 1, `EXAM_APPID` 3 with `appId`) and `auto`. For each online app builds master→slaves and real-IP maps (`machine_info.real_ip` for virtual machines) and records findings: master and slave on the same physical host, a master without slaves (double-checked with `redisCenter.hasSlaves`), cluster masters or sentinels on fewer than 3 hosts, a cluster host whose loss leaves fewer than `masters/2 + 1` masters (failover), cluster nodes in two network segments. `showAppTopologyExamResult` passes the findings to `appDailyDataCenter.noteAppTopologyDaily(yesterday, examResult)`. Public `check(appDescList)` returns the findings map; `checkAppsTopology(date)` runs it for every online app and returns `AppClientStatisticGather` rows (`topologyExamResult` 1 = findings, 0 = none, -1 = no info). |

## How it's wired
Both are `@Component("<SimpleName>") @Scope("prototype")`. As tasks they are enqueued with `app_id = -1` by `ExamToolController` (`addAppTopologyExamTask` with `EXAM_NON_TEST`, `addMachineExamTask`). `ExamToolController`, `AppStatController` and `com.sohu.cache.client.service.impl.AppClientStatisticGatherServiceImpl` also inject the `TopologyExamTask` bean and call `check`/`checkAppsTopology` directly without creating a task; `check` resets and reuses the bean's instance fields (`appType`, `instances`, `master_slaves`, ...), so those calls are not safe to run concurrently. `TopologyExamTask` declares its own `logger`, shadowing `BaseTask.logger`.

## Dependencies
- Uses: `com.sohu.cache.task`, `com.sohu.cache.task.constant` (`MachineExamContants`, `TopoloyExamContants`, `InstanceRoleEnum`, `TaskConstants`), `com.sohu.cache.machine.MachineCenter`, `com.sohu.cache.dao` (`AppDao`, `MachineDao`), `com.sohu.cache.web.service.AppService`, `com.sohu.cache.redis.RedisCenter`, `com.sohu.cache.stats.app.impl.AppDailyDataCenterImpl`, `com.sohu.cache.web.enums` (`ExamToolEnum`, `BooleanEnum`), `com.sohu.cache.constant.InstanceStatusEnum`.
- Used by: `com.sohu.cache.web.controller.ExamToolController`, `com.sohu.cache.web.controller.AppStatController`, `com.sohu.cache.client.service.impl.AppClientStatisticGatherServiceImpl`, `com.sohu.cache.web.service.impl.ToolServiceImpl` (uses `TopoloyExamContants`), `com.sohu.cache.task.impl.TaskServiceImpl`.

## Notes
- Neither exam fails on findings: every step after `init` returns `SUCCESS` (only `prepareAppParam` aborts, when no app is found), so the task status says nothing about the outcome; read `AppClientStatisticGather.topologyExamResult` or the daily topology data instead.
- `MachineExamTask.showMachineExamResult` is a placeholder; the machine findings exist only in memory for the lifetime of the run.
- `TopologyExamTask` imports `com.sohu.cache.constant.InstanceStatusEnum` (the general one) for `GOOD_STATUS`, while `com.sohu.cache.task.constant.InstanceInfoEnum` carries a same-named `InstanceStatusEnum` with different codes.

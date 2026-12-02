# `com.sohu.cache.task.impl`

Module: `cachecloud-web` · The `TaskServiceImpl` bean: task dispatcher and task factory.

## Purpose
The only implementation of `com.sohu.cache.task.TaskService`. Runs queued tasks on the shared executor, drives the step loop that persists progress in `task_queue`/`task_step_flow`, and offers the ~70 `addXxxTask` methods that controllers and parent tasks call to enqueue a task with its JSON parameters. Touch it to change how tasks are picked up or resumed, or to add the factory method for a new task type.

## Key classes
| Class | Role |
|---|---|
| `TaskServiceImpl` | `@Service`. `@PostConstruct init()` registers `TASK_EXECUTE_POOL` with `AsyncService` and caches this instance's `ip:port` (`IpUtil`) for the `execute_ip_port` columns. `executeNewTask()` promotes up to 20 `NEW` rows to `READY` and submits each `executeTask` as a `KeyCallable`. `executeTask(taskId)` is the step engine described in `com.sohu.cache.task`. Each `addXxxTask` builds a `Map<String,Object>`, serialises it with fastjson and calls `generateAndSaveTaskQueue` (status `NEW`, `errorCode` 0, `initParam` = `param`). Query methods catch exceptions and return empty lists; `updateParam`/`updateTaskFlowStatus` return `OperateResult`. |

## How it's wired
Single `@Service` bean picked up by component scan and injected by type as `TaskService`. Called by `com.sohu.cache.schedule.jobs.TaskExecuteJob` (Quartz, every 10 s), `TaskController`, the enqueueing controllers listed under `com.sohu.cache.task`, and every task class via `BaseTask.taskService`. Only `addAppKeyAnalysisTask` is `@Transactional`.

## Dependencies
- Uses: `com.sohu.cache.dao` (`TaskQueueDao`, `TaskStepFlowDao`, `TaskStepMetaDao`, `AppAuditDao`), `com.sohu.cache.async`, `com.sohu.cache.task` (`BaseTask`), `com.sohu.cache.task.constant`, `com.sohu.cache.task.entity`, `com.sohu.cache.task.util` (`SpringContextUtil`, `AppWechatUtil`), `com.sohu.cache.web.service.AppService`, `com.sohu.cache.web.util.IpUtil`, `com.sohu.cache.constant` (`AppCheckEnum`, `OperateResult`), `com.sohu.cache.web.enums.ExamToolEnum`, fastjson.
- Used by: see `com.sohu.cache.task`.

## Notes
- 37 live `add*Task` methods set `className = null` with a `//todo` that references a commented-out `TaskConstants` entry (pika, codis, redis-port/redis-migrate-tool, nutcracker, stop/start/flush, app offline, slave rebuild, failover, twemproxy-to-twemproxy migration, flush-ZK). `task_queue.class_name` is `NOT NULL`, so calling them fails at the insert. This includes `addTwemproxyAppTask` (so `TwemproxyAppDeployTask` cannot be enqueued) and `addNutCrackerInstallTask` (used by `TwemproxyAppDeployTask.createNutCrackerTask`).
- The diagnostic factories (`addAppScanKeyTask`, `addAppDelKeyTask`, `addAppBigKeyTask`, `addAppIdleKeyTask`, `addAppHotKeyTask`, `addAppSlotAnalysisTask`) default `redisServerNodes` to all master instances (`host:port` joined by `,`) when `nodes` is blank and parse them with `parseNodeInfo` (strips `{}`/`}`, splits on `:`, requires exactly two parts); they move the audit to `APP_ALLOCATE_RESOURCE` and store the task id in `app_audit`. `addAppScanCleanTask` instead receives a free-form `params` map, and the `addInstance*Task` methods also copy `parentTaskId` into the params under `"parentTaskId"`.
- `addRedisClusterAppTask` strips `RedisConstUtils.REDIS_VERSION_PREFIX` from the version; `addAppTopologyExamTask`, `addMachineExamTask`, `addMachineSyncTask` and `addResourceCompileTask` store `app_id = -1`.
- `TaskConstants.USER_INFO_KEY` carries the whole `AppUser` object for `addOffLineAppTask` but only the user name for `addResourceCompileTask`; `OffLineAppTask` and `PackCompileTask` parse it accordingly.
- Cloud VM task factories `addCloudVmProvisionTask` and `addCloudVmReleaseTask` enqueue `CloudVmProvisionTask` / `CloudVmReleaseTask` (`app_id = -1` by default) with JSON parameters under `TaskConstants.CLOUD_VM_*` keys.

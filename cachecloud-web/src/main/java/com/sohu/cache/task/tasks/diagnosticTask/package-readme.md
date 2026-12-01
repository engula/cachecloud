# `com.sohu.cache.task.tasks.diagnosticTask`

Module: `cachecloud-web` · On-demand key diagnostics (scan, big/idle/hot key, delete, slot analysis, scan-clean) as two-level task flows.

## Purpose
The task classes behind the tools page. Each diagnostic has an **app-level** task that selects the target nodes, creates one **instance-level** child task per `host:port` and waits for them, and an instance-level task that does the work against one Redis node and records a row in `diagnostic_task_record`. Touch this package to add or change a diagnostic. All fourteen are `@Component("<SimpleName>") @Scope("prototype")` extending `com.sohu.cache.task.BaseTask`; parameters come from the JSON built by the matching `TaskService.add*Task` (called from `AppToolController` for the app level, from the `App*` tasks for the instance level).

## Key classes
**App level.** Steps `init` → `checkAppParam` (app must be online) → `create…` → `wait…` (polls each child with `TaskConstants.REDIS_SERVER_DIAGNOSTIC_TIMEOUT`, 7200 s for scan-clean) → `updateAudit` (`AppCheckEnum.APP_PASS`). Nodes = the `redisServerNodes` param, or all master instances when absent (`BaseTask.buildRedisServerNodes`); nodes whose `taskId > 0` are skipped on a re-run.
| Class | Role |
|---|---|
| `AppScanKeyTask` | Fans out `InstanceScanKeyTask` with `pattern` and `size`; sleeps 120 s each time the cumulative dbsize crosses 20 M keys. |
| `AppScanCleanKeyTask` | Fans out `InstanceScanCleanKeyTask`, forwarding the whole `paramMap`. Resolves `nodes` = `allMaster`/`allSlave`/explicit list against the online instances and rejects a selection that contains a slave when `operateType` is clean or TTL reset. |
| `AppDelKeyTask` | Fans out `InstanceDelKeyTask` with `pattern`. |
| `AppBigKeyTask` | Fans out `InstanceBigKeyTask` with `fromBytes` and `size`. |
| `AppIdleKeyTask` | Fans out `InstanceIdleKeyTask` with `idleTime` and `size`. |
| `AppHotKeyTask` | Fans out `InstanceHotKeyTask` with `command`. |
| `AppSlotAnalysisTask` | Fans out `InstanceSlotAnalysisTask`. |

**Instance level.** Steps `init` → `checkIsRun` → one work step. Each inserts a `diagnostic_task_record` (`DiagnosticTypeEnum`, status 0) before scanning, writes its result into the application Redis, then calls `diagnosticTaskRecordDao.updateDiagnosticStatus(recordId, redisKey, 1 | 2, costMs)`. Keys are built by `ConstUtils` with `{taskId}` = the instance task id and `{hp}` = `host:port`.
| Class | Role |
|---|---|
| `InstanceScanKeyTask` | `SCAN [MATCH pattern] COUNT min(100, size)` until `size` keys or cursor end; result list in `cc:key:scan:{taskId}:{hp}`. Type `SCAN_KEY`. |
| `InstanceBigKeyTask` | Pipelined `MEMORY USAGE`; keeps keys with usage ≥ `fromBytes * 1024` (so `fromBytes` is KB; `toBytes` is accepted but never read); stops at `size` hits when `size > 0`. Hash key → bytes in `cc:key:bigkey:{taskId}:{hp}`. Type `BIG_KEY`. |
| `InstanceIdleKeyTask` | Pipelined `OBJECT IDLETIME`; keeps keys idle for more than `idleTime` days. Hash in `cc:key:idlekey:{taskId}:{hp}`. Type `IDLE_KEY`. |
| `InstanceHotKeyTask` | No scan: runs `command` via `redisCenter.executeAdminCommand(appId, host, port, command, 360000)` (6-minute timeout) and stores the string in `cc:key:hotkey:{taskId}:{hp}`. Type `HOT_KEY`. |
| `InstanceDelKeyTask` | Destructive: one full `SCAN MATCH` pass per pattern (comma-separated list allowed), pipelined `UNLINK` of every matched key; the deleted count is stored in the record's `redis_key` column. Type `DEL_KEY`. |
| `InstanceSlotAnalysisTask` | Pipelined `CLUSTER COUNTKEYSINSLOT` over the node's slots (`redisCenter.getClusterSlotsMap`); value `"countkeys:N"`, or `"countkeys:N; error:<ratio>; benchmark:M"` when the count deviates from the first non-empty slot by more than `ERROR_FACTOR` (1.0). Hash in `cc:key:slotAnalysis:{taskId}:{hp}`. Type `SLOT_ANALYSIS`. |
| `InstanceScanCleanKeyTask` | The only task with a dynamic step list: `init` plus exactly one of `analyseKeyMatch` (`operateType` "0"), `scanClean` ("1") or `scanResetTtl` ("2"). `SCAN MATCH pattern COUNT perCount` with two extra filters: a numeric comparison embedded in the pattern as `@Less{N}Less@` / `@More{N}More@` (replaced by `[0-9]*[0-9]` for `MATCH`, then compared from that character index) and a TTL window `ttlMore < ttl < ttlLess`. Analyse scans a slave (falls back to the node itself when `redisCenter.getMaster` returns null) and estimates memory from sampled `MEMORY USAGE`; clean pipelined `UNLINK`s on the given node; TTL reset pipelined `EXPIRE`s with a random value in `[ttlResetMore, ttlResetLess)`. Progress lines and at most 100 sampled keys are pushed to the list `cc:key:scanClean:{taskId}:{hp}`. Connects with the app password (`appDesc.getAppPassword()`) through `redisCenter.getJedis`. Type `SCAN_CLEAN`. |

## How it's wired
`AppToolController` (`com.sohu.cache.web.controller`) calls the `addApp*Task` methods; `TaskServiceImpl` uses `XxxTask.class.getSimpleName()` as `class_name` for all fourteen. Instance tasks carry `parentTaskId` both in `task_queue.parent_task_id` and in their params. Execution and logs (`cc:taskflow:{stepFlowId}`) follow `com.sohu.cache.task`; results are read back through the `redis_key` stored in `diagnostic_task_record`.

## Dependencies
- Uses: `com.sohu.cache.task`, `com.sohu.cache.task.constant` (`ScanCleanConstants`, `TaskConstants`, `InstanceRoleEnum`), `com.sohu.cache.task.entity.RedisServerNode`, `com.sohu.cache.redis` (`RedisCenter`, `AssistRedisService`, `PipelineUtil`), `com.sohu.cache.dao.DiagnosticTaskRecordDao`, `com.sohu.cache.entity.DiagnosticTaskRecord`, `com.sohu.cache.constant` (`DiagnosticTypeEnum`, `AppCheckEnum`), `com.sohu.cache.util.ConstUtils`, Jedis.
- Used by: `com.sohu.cache.task.impl.TaskServiceImpl` (bean names, factories), `com.sohu.cache.web.controller.AppToolController` (app level), the `App*` tasks (instance level).

## Notes
- Instance tasks record status 2 on the first failure and return `ABORT`; an empty instance (`dbsize` 0) finishes immediately with status 1 and an empty `redis_key`.
- `InstanceBigKeyTask`/`InstanceIdleKeyTask` treat `size <= -2` as invalid (`-1` = no limit), whereas `AppScanKeyTask` requires `size > 0`. `AppBigKeyTask`/`AppIdleKeyTask` never read `toBytes`.
- `ConstUtils.getInstanceDelKey` (`cc:key:del:…`) exists but `InstanceDelKeyTask` does not use it; `ScanCleanConstants.MAX_HANDLE_COUNT` is not read; `InstanceScanCleanKeyTask.unlinkBySlotAndPatch` and `unlinkByPatch` have no callers.
- Scan loops use `SCAN COUNT 100` with a 10 ms pause per batch and end at the cursor `0` or when `size` results are collected (`-1` = unlimited). Errors inside the loop are logged and the loop continues; only `JedisRedirectionException` is explicitly skipped.
